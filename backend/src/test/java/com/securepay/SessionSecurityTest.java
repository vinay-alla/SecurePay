package com.securepay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Sessions, refresh-token rotation, cookie protections, browser headers and what one customer may see of another. */
@SpringBootTest(properties = {"securepay.scheduler.enabled=false", "securepay.security.login-requests-per-minute=1000", TestClockConfig.IN_MEMORY_DB})
@AutoConfigureMockMvc
@Import(TestClockConfig.class)
class SessionSecurityTest {

    private static final String CLIENT = "X-SecurePay-Client";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    record Session(String token, String refresh) {
    }

    @Test
    void signInSetsAnHttpOnlyStrictCookieAndKeepsTheRefreshTokenOutOfTheBody() throws Exception {
        MockHttpServletResponse res = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(registerBody("cookie-" + UUID.randomUUID() + "@test.local")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andReturn().getResponse();
        String cookie = res.getHeader("Set-Cookie");
        assertThat(cookie).contains("sp_refresh=").contains("HttpOnly").contains("SameSite=Strict").contains("Path=/api/auth");
    }

    @Test
    void refreshRotatesTheTokenAndAReusedOldTokenEndsTheSession() throws Exception {
        Session s = register();
        Session next = refresh(s.refresh());
        assertThat(next.refresh()).isNotEqualTo(s.refresh());
        mvc.perform(get("/api/accounts").header("Authorization", "Bearer " + next.token())).andExpect(status().isOk());

        // Within a few seconds the old token is still accepted once more (two tabs), but gets no new cookie.
        mvc.perform(post("/api/auth/refresh").header(CLIENT, "web").cookie(new Cookie("sp_refresh", s.refresh())))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Set-Cookie"));

        // Rotate once more; now the first token is two generations old: someone has a copy, so the session ends.
        Session third = refresh(next.refresh());
        mvc.perform(post("/api/auth/refresh").header(CLIENT, "web").cookie(new Cookie("sp_refresh", s.refresh())))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/accounts").header("Authorization", "Bearer " + third.token())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/refresh").header(CLIENT, "web").cookie(new Cookie("sp_refresh", third.refresh())))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshNeedsTheAppHeaderAndAnAllowedOrigin() throws Exception {
        Session s = register();
        mvc.perform(post("/api/auth/refresh").cookie(new Cookie("sp_refresh", s.refresh())))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/refresh").header(CLIENT, "web").header("Origin", "https://evil.example")
                        .cookie(new Cookie("sp_refresh", s.refresh())))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/refresh").header(CLIENT, "web").header("Origin", "http://localhost:5173")
                        .cookie(new Cookie("sp_refresh", s.refresh())))
                .andExpect(status().isOk());
    }

    @Test
    void sessionsCanBeListedAndEndedOneByOne() throws Exception {
        String email = "sessions-" + UUID.randomUUID() + "@test.local";
        Session first = register(email);
        Session second = login(email);
        String list = mvc.perform(get("/api/auth/sessions").header("Authorization", "Bearer " + second.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andReturn().getResponse().getContentAsString();
        long other = 0;
        for (JsonNode n : json.readTree(list)) if (!n.get("current").asBoolean()) other = n.get("id").asLong();
        mvc.perform(delete("/api/auth/sessions/" + other).header("Authorization", "Bearer " + second.token()))
                .andExpect(status().isOk());
        mvc.perform(get("/api/accounts").header("Authorization", "Bearer " + first.token())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/accounts").header("Authorization", "Bearer " + second.token())).andExpect(status().isOk());

        mvc.perform(post("/api/auth/logout").header(CLIENT, "web").cookie(new Cookie("sp_refresh", second.refresh())))
                .andExpect(status().isOk());
        mvc.perform(get("/api/accounts").header("Authorization", "Bearer " + second.token())).andExpect(status().isUnauthorized());
    }

    @Test
    void pagesCarryBrowserSecurityHeaders() throws Exception {
        mvc.perform(get("/api/support/faq"))
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.containsString("script-src 'self'")))
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.containsString("object-src 'none'")))
                .andExpect(header().string("Referrer-Policy", "same-origin"))
                .andExpect(header().exists("Permissions-Policy"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }

    @Test
    void aRecipientSeesNeitherFailedPaymentsNorTheSendersRiskDetails() throws Exception {
        Session alice = register();
        Session bob = register();
        String bobAccount = firstAccountNumber(bob);
        long aliceAccount = json.readTree(mvc.perform(get("/api/accounts").header("Authorization", "Bearer " + alice.token()))
                .andReturn().getResponse().getContentAsString()).get(0).get("id").asLong();
        mvc.perform(put("/api/pay/pin").header("Authorization", "Bearer " + alice.token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"pin\":\"8023\",\"password\":\"Test@12345\"}")).andExpect(status().isOk());

        // More than Alice has: the payment fails, and the failure is Alice's business only.
        String failed = mvc.perform(post("/api/transactions/transfer").header("Authorization", "Bearer " + alice.token())
                        .header("Idempotency-Key", UUID.randomUUID().toString()).header("X-Payment-Pin", "8023")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fromAccountId\":" + aliceAccount + ",\"toAccountNumber\":\"" + bobAccount + "\",\"amount\":99999999}"))
                .andExpect(status().isUnprocessableEntity())
                .andReturn().getResponse().getContentAsString();
        long id = json.readTree(failed).get("transaction").get("id").asLong();

        mvc.perform(get("/api/transactions/" + id).header("Authorization", "Bearer " + bob.token())).andExpect(status().isNotFound());
        mvc.perform(get("/api/transactions").header("Authorization", "Bearer " + bob.token()))
                .andExpect(jsonPath("$.items[?(@.id == " + id + ")]").doesNotExist());
        mvc.perform(get("/api/transactions").param("status", "FAILED").header("Authorization", "Bearer " + alice.token()))
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].failureReason").isNotEmpty());
    }

    @Test
    void historyFiltersAreValidated() throws Exception {
        Session s = register();
        mvc.perform(get("/api/transactions").param("min", "-5").header("Authorization", "Bearer " + s.token()))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/transactions").param("q", "'; drop table users; --").param("direction", "DEBIT")
                        .header("Authorization", "Bearer " + s.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
    }

    // ------------------------------------------------------------------ helpers

    private Session register() throws Exception {
        return register("user-" + UUID.randomUUID() + "@test.local");
    }

    private Session register(String email) throws Exception {
        return session(mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(registerBody(email)))
                .andExpect(status().isCreated()).andReturn().getResponse());
    }

    private Session login(String email) throws Exception {
        return session(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Test@12345\"}"))
                .andExpect(status().isOk()).andReturn().getResponse());
    }

    private Session refresh(String token) throws Exception {
        return session(mvc.perform(post("/api/auth/refresh").header(CLIENT, "web").cookie(new Cookie("sp_refresh", token)))
                .andExpect(status().isOk()).andReturn().getResponse());
    }

    private Session session(MockHttpServletResponse res) throws Exception {
        Cookie c = res.getCookie("sp_refresh");
        return new Session(json.readTree(res.getContentAsString()).get("token").asText(), c == null ? null : c.getValue());
    }

    private String firstAccountNumber(Session s) throws Exception {
        return json.readTree(mvc.perform(get("/api/accounts").header("Authorization", "Bearer " + s.token()))
                .andReturn().getResponse().getContentAsString()).get(0).get("accountNumber").asText();
    }

    private static String registerBody(String email) {
        return "{\"fullName\":\"Test User\",\"email\":\"" + email + "\",\"password\":\"Test@12345\"}";
    }
}
