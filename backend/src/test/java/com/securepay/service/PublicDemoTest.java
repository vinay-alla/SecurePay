package com.securepay.service;

import com.securepay.TestClockConfig;
import com.securepay.dto.AuthDtos.*;
import com.securepay.exception.ApiException;
import com.securepay.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Features for the public deployment: authenticator-app sign-in, shared demo logins, daily reset, rate limits. */
@SpringBootTest(properties = {
        "securepay.scheduler.enabled=false",
        "securepay.demo.public-demo=true",
        "securepay.security.login-requests-per-minute=1000",
        "securepay.security.api-requests-per-minute=40",
        "securepay.security.registrations-per-hour=2",
        // Own database: the reset test empties it, which must not touch the other test classes' data.
        "spring.datasource.url=jdbc:h2:mem:securepay-public-demo;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
                + "DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"})
@AutoConfigureMockMvc
@Import(TestClockConfig.class)
class PublicDemoTest {

    private static final String PASSWORD = "Test@12345";
    private static final ClientInfo CLIENT = new ClientInfo("127.0.0.1", "JUnit", "device-1");

    @Autowired AuthService auth;
    @Autowired TotpService totp;
    @Autowired PinService pins;
    @Autowired DemoResetService demoReset;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired Clock clock;
    @Autowired MockMvc mvc;

    @Test
    void authenticatorAppSignInWithReplayProtectionAndRecoveryCodes() {
        String email = "totp-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
        Long id = auth.register(new RegisterRequest("Tara", email, PASSWORD), CLIENT).user().id();

        TotpService.Setup setup = totp.startSetup(id);
        assertThat(setup.otpauthUri()).startsWith("otpauth://totp/SecurePay%3A").contains("secret=" + setup.secret());
        byte[] secret = TotpService.decodeBase32(setup.secret());
        long step = clock.instant().getEpochSecond() / TotpService.STEP_SECONDS;

        assertThatThrownBy(() -> totp.enable(id, "000000".equals(TotpService.code(secret, step)) ? "111111" : "000000"))
                .isInstanceOf(ApiException.class);
        List<String> recovery = totp.enable(id, TotpService.code(secret, step));
        assertThat(recovery).hasSize(8).allMatch(c -> c.matches("[a-z2-9]{5}-[a-z2-9]{5}"));
        assertThat(auth.me(id).totpEnabled()).isTrue();

        // Password alone is not enough: sign-in asks for the app's code, and no code is emailed or shown.
        AuthResponse first = auth.login(new LoginRequest(email, PASSWORD), CLIENT);
        assertThat(first.twoFactorRequired()).isTrue();
        assertThat(first.twoFactorMethod()).isEqualTo("TOTP");
        assertThat(first.demoCode()).isNull();

        // The code already used to turn TOTP on cannot be replayed.
        assertThatThrownBy(() -> auth.verifyLogin(new VerifyCodeRequest(first.challenge(), TotpService.code(secret, step)), CLIENT))
                .isInstanceOf(ApiException.class);
        // The next step's code (clock drift window) works once...
        AuthResponse ok = auth.verifyLogin(new VerifyCodeRequest(first.challenge(), TotpService.code(secret, step + 1)), CLIENT);
        assertThat(ok.token()).isNotBlank();

        // ...and a recovery code works exactly once.
        AuthResponse second = auth.login(new LoginRequest(email, PASSWORD), CLIENT);
        assertThat(auth.verifyLogin(new VerifyCodeRequest(second.challenge(), recovery.get(0).toUpperCase()), CLIENT).token()).isNotBlank();
        AuthResponse third = auth.login(new LoginRequest(email, PASSWORD), CLIENT);
        assertThatThrownBy(() -> auth.verifyLogin(new VerifyCodeRequest(third.challenge(), recovery.get(0)), CLIENT))
                .isInstanceOf(ApiException.class);
        assertThat(totp.status(id).recoveryCodesLeft()).isEqualTo(7);

        // Turning it off needs the password and a valid code.
        assertThatThrownBy(() -> totp.disable(id, "Wrong@12345", recovery.get(1))).isInstanceOf(ApiException.class);
        totp.disable(id, PASSWORD, recovery.get(1));
        assertThat(auth.login(new LoginRequest(email, PASSWORD), CLIENT).token()).isNotBlank();
    }

    @Test
    void sharedDemoLoginsCannotBeLockedOrTakenOver() {
        Long demo = users.findByEmailIgnoreCase("demo@securepay.local").orElseThrow().getId();
        assertThatThrownBy(() -> auth.changePassword(demo, new ChangePasswordRequest("Demo@12345", "Other@12345"), new ClientInfo("127.0.0.1", "JUnit", "x")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> pins.setPin(demo, "8023", "Demo@12345"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> totp.startSetup(demo))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        // Ten wrong passwords do not lock the shared login for everyone else.
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> auth.login(new LoginRequest("demo@securepay.local", "Wrong@12345"), CLIENT))
                    .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));
        }
        assertThat(auth.login(new LoginRequest("demo@securepay.local", "Demo@12345"), CLIENT).token()).isNotBlank();
    }

    @Test
    void publicConfigListsTheDemoLogins() throws Exception {
        mvc.perform(get("/api/public/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.publicDemo").value(true))
                .andExpect(jsonPath("$.codesOnScreen").value(true))
                .andExpect(jsonPath("$.emailDelivery").value("none"))
                .andExpect(jsonPath("$.nextResetAt").exists())
                .andExpect(jsonPath("$.demoLogins[0].email").value("demo@securepay.local"));
    }

    @Test
    void visitorsNeverSeeEachOthersIpAddress() {
        ClientInfo visitor = new ClientInfo("203.0.113.9", "JUnit", "visitor-" + UUID.randomUUID());
        Long demo = users.findByEmailIgnoreCase("demo@securepay.local").orElseThrow().getId();
        Integer alertsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM alerts WHERE user_id = ?", Integer.class, demo);

        auth.login(new LoginRequest("demo@securepay.local", "Demo@12345"), visitor);
        String email = "ip-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
        auth.register(new RegisterRequest("Visitor", email, PASSWORD), CLIENT);
        auth.login(new LoginRequest(email, PASSWORD), visitor); // new device: the admin login can read this alert

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM alerts WHERE user_id = ?", Integer.class, demo)).isEqualTo(alertsBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM alerts WHERE type = 'NEW_DEVICE_LOGIN' AND message LIKE '%IP hidden%'", Integer.class)).isPositive();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM alerts WHERE message LIKE '%203.0.113.9%'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM login_history WHERE ip_address = '203.0.113.9'", Integer.class)).isZero();
    }

    @Test
    void dailyResetWipesVisitorDataAndRestoresTheDemo() {
        String email = "visitor-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
        Long visitor = auth.register(new RegisterRequest("Visitor", email, PASSWORD), CLIENT).user().id();
        Long demoBefore = users.findByEmailIgnoreCase("demo@securepay.local").orElseThrow().getId();
        jdbc.update("UPDATE fraud_rules SET points = 99, enabled = FALSE WHERE code = 'NEW_DEVICE'");

        demoReset.reset();

        assertThat(users.findById(visitor)).isEmpty();
        assertThat(users.findByEmailIgnoreCase(email)).isEmpty();
        Long demoAfter = users.findByEmailIgnoreCase("demo@securepay.local").orElseThrow().getId();
        // New ids, so every token issued before the reset now points at no user and is rejected.
        assertThat(demoAfter).isGreaterThan(demoBefore);
        assertThat(jdbc.queryForObject("SELECT points FROM fraud_rules WHERE code = 'NEW_DEVICE'", Integer.class)).isEqualTo(15);
        assertThat(jdbc.queryForObject("SELECT enabled FROM fraud_rules WHERE code = 'NEW_DEVICE'", Boolean.class)).isTrue();
        assertThat(auth.login(new LoginRequest("demo@securepay.local", "Demo@12345"), CLIENT).token()).isNotBlank();
        Integer imbalance = jdbc.queryForObject("SELECT COUNT(*) FROM accounts WHERE balance_paise < 0 AND system_account = FALSE", Integer.class);
        assertThat(imbalance).isZero();
    }

    @Test
    void aResetMissedWhileTheServerSleptRunsAtTheNextStart() {
        String email = "sleep-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
        auth.register(new RegisterRequest("Visitor", email, PASSWORD), CLIENT);
        // The test clock says noon, so the last 03:00 was nine hours ago.
        lastResetWas(Duration.ofHours(8));
        demoReset.catchUp();
        assertThat(users.findByEmailIgnoreCase(email)).as("already reset since 03:00").isPresent();

        // A visitor's rule edit must not become the new default just because the server restarted afterwards.
        jdbc.update("UPDATE fraud_rules SET enabled = FALSE WHERE code = 'NEW_DEVICE'");
        lastResetWas(Duration.ofHours(10));
        demoReset.catchUp();
        assertThat(users.findByEmailIgnoreCase(email)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT enabled FROM fraud_rules WHERE code = 'NEW_DEVICE'", Boolean.class)).isTrue();

        auth.register(new RegisterRequest("Visitor", email, PASSWORD), CLIENT);
        demoReset.catchUp();
        assertThat(users.findByEmailIgnoreCase(email)).as("runs once, not at every start").isPresent();
    }

    private void lastResetWas(Duration ago) {
        jdbc.update("UPDATE demo_state SET last_reset_at = ?", clock.instant().minus(ago).atOffset(ZoneOffset.UTC));
    }

    @Test
    void registrationsAndApiCallsAreRateLimitedPerIp() throws Exception {
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/auth/register").with(r -> { r.setRemoteAddr("10.9.9.9"); return r; })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"fullName\":\"R\",\"email\":\"r" + i + UUID.randomUUID().toString().substring(0, 6)
                                    + "@test.local\",\"password\":\"" + PASSWORD + "\"}"))
                    .andExpect(status().isCreated());
        }
        mvc.perform(post("/api/auth/register").with(r -> { r.setRemoteAddr("10.9.9.9"); return r; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"R\",\"email\":\"r3@test.local\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isTooManyRequests());

        for (int i = 0; i < 40; i++) {
            mvc.perform(get("/api/public/config").with(r -> { r.setRemoteAddr("10.8.8.8"); return r; }))
                    .andExpect(status().isOk());
        }
        mvc.perform(get("/api/public/config").with(r -> { r.setRemoteAddr("10.8.8.8"); return r; }))
                .andExpect(status().isTooManyRequests());
        // Another visitor is unaffected.
        mvc.perform(get("/api/public/config").with(r -> { r.setRemoteAddr("10.7.7.7"); return r; }))
                .andExpect(status().isOk());
    }
}
