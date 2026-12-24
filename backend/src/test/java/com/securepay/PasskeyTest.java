package com.securepay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/** Passkey sign-in over the real API. The "phone" is a small WebAuthn authenticator at the end of this file. */
@SpringBootTest(properties = {"securepay.scheduler.enabled=false", "securepay.security.login-requests-per-minute=1000",
        "securepay.app-url=https://pay.securepay.test", "securepay.demo.public-demo=true",
        "spring.datasource.url=jdbc:h2:mem:securepay-passkeys;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
                + "DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"})
@AutoConfigureMockMvc
@Import(TestClockConfig.class)
class PasskeyTest {

    private static final String PASSWORD = "Test@12345";
    private static final String SITE = "https://pay.securepay.test";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;

    @Test
    void aPasskeySignsInWithoutPasswordOrCode() throws Exception {
        Customer c = customer();
        Phone phone = new Phone();
        addPasskey(c, phone, "My phone");
        jdbc.update("UPDATE users SET two_factor_enabled = TRUE WHERE id = ?", c.id);

        MockHttpServletResponse res = signIn(phone);

        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(200);
        JsonNode body = json.readTree(res.getContentAsString());
        assertThat(body.path("user").path("email").asText()).isEqualTo(c.email);
        assertThat(body.path("twoFactorRequired").asBoolean()).isFalse(); // the phone already checked the person
        assertThat(res.getHeader("Set-Cookie")).contains("sp_refresh=").contains("HttpOnly");
        String token = body.path("token").asText();
        assertThat(call(HttpMethod.GET, "/api/accounts", token, null).getStatus()).isEqualTo(200);
        JsonNode list = json.readTree(call(HttpMethod.GET, "/api/auth/passkeys", token, null).getContentAsString());
        assertThat(list).hasSize(1);
        assertThat(list.get(0).path("label").asText()).isEqualTo("My phone");
        assertThat(list.get(0).path("lastUsedAt").isNull()).isFalse();
        // Password and emailed code still work next to it.
        assertThat(json.readTree(login(c.email, PASSWORD).getContentAsString()).path("twoFactorRequired").asBoolean()).isTrue();
    }

    @Test
    void addingAPasskeyNeedsThePasswordAndIsAnnounced() throws Exception {
        Customer c = customer();
        assertThat(call(HttpMethod.POST, "/api/auth/passkeys/options", null, Map.of("password", PASSWORD)).getStatus()).isEqualTo(401);
        assertThat(call(HttpMethod.POST, "/api/auth/passkeys/options", c.token, Map.of("password", "Wrong@12345")).getStatus()).isEqualTo(400);

        addPasskey(c, new Phone(), "Laptop");
        assertThat(call(HttpMethod.GET, "/api/alerts", c.token, null).getContentAsString()).contains("PASSKEY_ADDED");
    }

    @Test
    void theAnswerToOneChallengeWorksOnce() throws Exception {
        Phone phone = new Phone();
        addPasskey(customer(), phone, "Phone");
        JsonNode options = signInOptions();
        Map<String, Object> answer = Map.of("ceremony", options.path("ceremony").asText(),
                "credential", phone.signIn(options.path("publicKey"), SITE, true));
        assertThat(call(HttpMethod.POST, "/api/auth/login/passkey", null, answer).getStatus()).isEqualTo(200);
        assertThat(call(HttpMethod.POST, "/api/auth/login/passkey", null, answer).getStatus()).isEqualTo(401);

        // An answer to one challenge does not fit another.
        JsonNode other = signInOptions();
        assertThat(call(HttpMethod.POST, "/api/auth/login/passkey", null, Map.of("ceremony", other.path("ceremony").asText(),
                "credential", answer.get("credential"))).getStatus()).isEqualTo(401);
    }

    @Test
    void anExpiredChallengeIsRefused() throws Exception {
        Phone phone = new Phone();
        addPasskey(customer(), phone, "Phone");
        JsonNode options = signInOptions();
        jdbc.update("UPDATE passkey_ceremonies SET expires_at = TIMESTAMP WITH TIME ZONE '2026-06-15 06:00:00+00'");
        assertThat(answer(options, phone.signIn(options.path("publicKey"), SITE, true)).getStatus()).isEqualTo(401);
    }

    @Test
    void aLookalikeSiteAnUnverifiedPersonAndAForeignKeyAreRefused() throws Exception {
        Phone phone = new Phone();
        addPasskey(customer(), phone, "Phone");

        JsonNode options = signInOptions();
        assertThat(answer(options, phone.signIn(options.path("publicKey"), "https://pay-securepay.example", true)).getStatus()).isEqualTo(401);
        options = signInOptions();
        assertThat(answer(options, phone.signIn(options.path("publicKey"), SITE, false)).getStatus()).isEqualTo(401);
        options = signInOptions();
        Phone thief = new Phone();
        thief.credentialId = phone.credentialId;
        thief.userHandle = phone.userHandle;
        assertThat(answer(options, thief.signIn(options.path("publicKey"), SITE, true)).getStatus()).isEqualTo(401);
        assertThat(call(HttpMethod.POST, "/api/auth/login/passkey", null,
                Map.of("ceremony", "nonsense", "credential", Map.of("id", "x"))).getStatus()).isEqualTo(401);

        assertThat(signIn(phone).getStatus()).isEqualTo(200);
    }

    @Test
    void aRemovedPasskeyStopsWorkingAndOnlyItsOwnerCanRemoveIt() throws Exception {
        Customer c = customer();
        Phone phone = new Phone();
        long id = addPasskey(c, phone, "Phone");
        assertThat(call(HttpMethod.DELETE, "/api/auth/passkeys/" + id, customer().token, null).getStatus()).isEqualTo(404);
        assertThat(signIn(phone).getStatus()).isEqualTo(200);
        assertThat(call(HttpMethod.DELETE, "/api/auth/passkeys/" + id, c.token, null).getStatus()).isEqualTo(200);
        assertThat(signIn(phone).getStatus()).isEqualTo(401);
    }

    @Test
    void aDisabledUserCannotSignInWithAPasskey() throws Exception {
        Customer c = customer();
        Phone phone = new Phone();
        addPasskey(c, phone, "Phone");
        jdbc.update("UPDATE users SET status = 'DISABLED' WHERE id = ?", c.id);
        assertThat(signIn(phone).getStatus()).isEqualTo(403);
    }

    @Test
    void theSharedDemoLoginCannotGetAPasskey() throws Exception {
        String token = json.readTree(login("demo@securepay.local", "Demo@12345").getContentAsString()).path("token").asText();
        MockHttpServletResponse res = call(HttpMethod.POST, "/api/auth/passkeys/options", token, Map.of("password", "Demo@12345"));
        assertThat(res.getStatus()).isEqualTo(403);
        assertThat(res.getContentAsString()).contains("shared demo login");
    }

    // ------------------------------------------------------------------ helpers

    private record Customer(long id, String email, String token) {
    }

    private Customer customer() throws Exception {
        String email = "key-" + UUID.randomUUID() + "@test.local";
        JsonNode body = json.readTree(call(HttpMethod.POST, "/api/auth/register", null,
                Map.of("fullName", "Asha", "email", email, "password", PASSWORD)).getContentAsString());
        return new Customer(body.path("user").path("id").asLong(), email, body.path("token").asText());
    }

    private long addPasskey(Customer c, Phone phone, String label) throws Exception {
        MockHttpServletResponse res = call(HttpMethod.POST, "/api/auth/passkeys/options", c.token, Map.of("password", PASSWORD));
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(200);
        JsonNode options = json.readTree(res.getContentAsString());
        assertThat(options.path("publicKey").path("rp").path("id").asText()).isEqualTo("pay.securepay.test");
        assertThat(options.path("publicKey").path("user").path("name").asText()).isEqualTo(c.email);
        res = call(HttpMethod.POST, "/api/auth/passkeys", c.token, Map.of("ceremony", options.path("ceremony").asText(),
                "label", label, "credential", phone.create(options.path("publicKey"), SITE)));
        assertThat(res.getStatus()).as(res.getContentAsString()).isEqualTo(201);
        return json.readTree(res.getContentAsString()).path("id").asLong();
    }

    private JsonNode signInOptions() throws Exception {
        return json.readTree(call(HttpMethod.POST, "/api/auth/login/passkey/options", null, null).getContentAsString());
    }

    private MockHttpServletResponse answer(JsonNode options, Map<String, Object> credential) throws Exception {
        return call(HttpMethod.POST, "/api/auth/login/passkey", null,
                Map.of("ceremony", options.path("ceremony").asText(), "credential", credential));
    }

    private MockHttpServletResponse signIn(Phone phone) throws Exception {
        JsonNode options = signInOptions();
        return answer(options, phone.signIn(options.path("publicKey"), SITE, true));
    }

    private MockHttpServletResponse login(String email, String password) throws Exception {
        return call(HttpMethod.POST, "/api/auth/login", null, Map.of("email", email, "password", password));
    }

    private MockHttpServletResponse call(HttpMethod method, String path, String token, Object body) throws Exception {
        MockHttpServletRequestBuilder r = request(method, path).contentType(MediaType.APPLICATION_JSON);
        if (token != null) r.header("Authorization", "Bearer " + token);
        if (body != null) r.content(json.writeValueAsString(body));
        return mvc.perform(r).andReturn().getResponse();
    }

    /** An authenticator with one ES256 key: builds the bytes a browser would send (WebAuthn level 2, "none" attestation). */
    private static final class Phone {
        private static final int USER_PRESENT = 0x01;
        private static final int USER_VERIFIED = 0x04;
        private static final int HAS_KEY = 0x40;

        private final KeyPair key;
        private byte[] credentialId = new byte[16];
        private String userHandle;
        private int uses;

        Phone() throws GeneralSecurityException {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"));
            key = g.generateKeyPair();
            new SecureRandom().nextBytes(credentialId);
        }

        Map<String, Object> create(JsonNode options, String origin) throws Exception {
            userHandle = options.path("user").path("id").asText();
            byte[] authData = join(authData(options.path("rp").path("id").asText(), USER_PRESENT | USER_VERIFIED | HAS_KEY),
                    new byte[16], new byte[]{0, (byte) credentialId.length}, credentialId, publicKey());
            // CBOR: {"fmt": "none", "attStmt": {}, "authData": <bytes>}
            byte[] attestation = join(new byte[]{(byte) 0xa3, 0x63}, ascii("fmt"), new byte[]{0x64}, ascii("none"), new byte[]{0x67},
                    ascii("attStmt"), new byte[]{(byte) 0xa0, 0x68}, ascii("authData"), new byte[]{0x58, (byte) authData.length}, authData);
            return credential(Map.of("clientDataJSON", b64(clientData("webauthn.create", options, origin)),
                    "attestationObject", b64(attestation)));
        }

        Map<String, Object> signIn(JsonNode options, String origin, boolean verified) throws Exception {
            byte[] authData = authData(options.path("rpId").asText(), USER_PRESENT | (verified ? USER_VERIFIED : 0));
            byte[] clientData = clientData("webauthn.get", options, origin);
            Signature s = Signature.getInstance("SHA256withECDSA");
            s.initSign(key.getPrivate());
            s.update(authData);
            s.update(sha256(clientData));
            return credential(Map.of("clientDataJSON", b64(clientData), "authenticatorData", b64(authData),
                    "signature", b64(s.sign()), "userHandle", userHandle));
        }

        private Map<String, Object> credential(Map<String, Object> response) {
            return Map.of("id", b64(credentialId), "type", "public-key", "clientExtensionResults", Map.of(), "response", response);
        }

        private byte[] authData(String rpId, int flags) throws GeneralSecurityException {
            return join(sha256(ascii(rpId)), new byte[]{(byte) flags}, ByteBuffer.allocate(4).putInt(++uses).array());
        }

        /** COSE key: {1: 2 (EC2), 3: -7 (ES256), -1: 1 (P-256), -2: x, -3: y}. */
        private byte[] publicKey() {
            var w = ((ECPublicKey) key.getPublic()).getW();
            return join(new byte[]{(byte) 0xa5, 1, 2, 3, 0x26, 0x20, 1, 0x21, 0x58, 32}, bytes32(w.getAffineX().toByteArray()),
                    new byte[]{0x22, 0x58, 32}, bytes32(w.getAffineY().toByteArray()));
        }

        private static byte[] clientData(String type, JsonNode options, String origin) {
            return ascii("{\"type\":\"" + type + "\",\"challenge\":\"" + options.path("challenge").asText()
                    + "\",\"origin\":\"" + origin + "\",\"crossOrigin\":false}");
        }

        private static byte[] bytes32(byte[] n) {
            byte[] out = new byte[32];
            int length = Math.min(32, n.length);
            System.arraycopy(n, n.length - length, out, 32 - length, length);
            return out;
        }

        private static byte[] join(byte[]... parts) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Arrays.stream(parts).forEach(out::writeBytes);
            return out.toByteArray();
        }

        private static byte[] sha256(byte[] b) throws GeneralSecurityException {
            return MessageDigest.getInstance("SHA-256").digest(b);
        }

        private static byte[] ascii(String s) {
            return s.getBytes(StandardCharsets.US_ASCII);
        }

        private static String b64(byte[] b) {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        }
    }
}
