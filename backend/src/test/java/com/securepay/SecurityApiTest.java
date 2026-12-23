package com.securepay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.model.User;
import com.securepay.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// The test clock never moves, so the per-minute auth rate limit is raised to avoid counting every test together.
@SpringBootTest(properties = {"securepay.scheduler.enabled=false", "securepay.security.login-requests-per-minute=1000", TestClockConfig.IN_MEMORY_DB})
@AutoConfigureMockMvc
@Import(TestClockConfig.class)
class SecurityApiTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired UserRepository users;
    @MockitoSpyBean PasswordEncoder encoder;

    @Test
    void protectedEndpointsNeedAToken() throws Exception {
        mvc.perform(get("/api/accounts")).andExpect(status().isUnauthorized());
    }

    @Test
    void customersCannotUseAdminEndpoints() throws Exception {
        String token = registerAndGetToken();
        mvc.perform(get("/api/admin/stats").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/accounts").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].type").value("SAVINGS"));
    }

    @Test
    void weakPasswordsAreRejected() throws Exception {
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Weak\",\"email\":\"weak@test.local\",\"password\":\"password\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.password").exists());
    }

    @Test
    void transfersRequireAnIdempotencyKey() throws Exception {
        String token = registerAndGetToken();
        mvc.perform(post("/api/transactions/transfer").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fromAccountId\":1,\"toAccountNumber\":\"SP1\",\"amount\":10}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void repeatedWrongPasswordsLockSignIn() throws Exception {
        String email = "lock-" + UUID.randomUUID() + "@test.local";
        register(email);
        String wrong = "{\"email\":\"" + email + "\",\"password\":\"Wrong@12345\"}";
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(wrong))
                    .andExpect(status().isUnauthorized());
        }
        // Locked: the right password is refused too, with exactly the answer an email without an account gets.
        assertThat(users.findByEmailIgnoreCase(email).orElseThrow().getLockedUntil()).isNotNull();
        String right = "{\"email\":\"" + email + "\",\"password\":\"Test@12345\"}";
        String nobody = right.replace(email, "nobody-" + UUID.randomUUID() + "@test.local");
        assertThat(refusal(right)).isEqualTo(refusal(nobody));
    }

    /** Everything a stranger can see in a refused sign-in, apart from the clock. */
    private String refusal(String body) throws Exception {
        var res = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized()).andReturn().getResponse();
        return res.getContentAsString().replaceAll("\"timestamp\":\"[^\"]*\"", "") + res.getHeaderNames();
    }

    /** A locked account must also cost the slow password check, or its fast answer would give it away. */
    @Test
    void aLockedAccountIsAsSlowAsAnUnknownOne() throws Exception {
        String email = "slow-" + UUID.randomUUID() + "@test.local";
        register(email);
        User user = users.findByEmailIgnoreCase(email).orElseThrow();
        user.setLockedUntil(java.time.Instant.parse("2100-01-01T00:00:00Z"));
        users.save(user);
        String body = "{\"email\":\"" + email + "\",\"password\":\"Test@12345\"}";
        clearInvocations(encoder);
        refusal(body);
        verify(encoder, times(1)).matches(any(), any());
    }

    @Test
    void signOutEverywhereInvalidatesExistingTokens() throws Exception {
        String token = registerAndGetToken();
        mvc.perform(post("/api/auth/logout-all").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mvc.perform(get("/api/accounts").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void twoStepSignInRequiresTheCode() throws Exception {
        String email = "twofa-" + UUID.randomUUID() + "@test.local";
        String token = register(email);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/auth/profile")
                        .header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"twoFactorEnabled\":true}"))
                .andExpect(status().isOk());
        String login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Test@12345\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.twoFactorRequired").value(true))
                .andExpect(jsonPath("$.token").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        JsonNode challenge = json.readTree(login);
        String code = challenge.get("demoCode").asText();
        String wrong = code.equals("000000") ? "111111" : "000000";
        String body = "{\"challenge\":\"%s\",\"code\":\"%s\"}";
        mvc.perform(post("/api/auth/login/verify").contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted(challenge.get("challenge").asText(), wrong)))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/auth/login/verify").contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted(challenge.get("challenge").asText(), code)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty());
    }

    private String registerAndGetToken() throws Exception {
        return register("user-" + UUID.randomUUID() + "@test.local");
    }

    private String register(String email) throws Exception {
        String body = "{\"fullName\":\"Test User\",\"email\":\"" + email + "\",\"password\":\"Test@12345\"}";
        String response = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode node = json.readTree(response);
        return node.get("token").asText();
    }
}
