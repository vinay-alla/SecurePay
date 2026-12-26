package com.securepay.security;

import com.securepay.config.SecurePayProperties;
import com.securepay.model.User;
import com.sun.management.ThreadMXBean;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.security.KeyPair;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Only our own signed, unexpired tokens are believed, and refusing any other costs next to nothing. */
class JwtServiceTest {

    private static final String SECRET = "a-test-secret-with-more-than-32-characters";
    private static final Instant NOW = Instant.parse("2026-06-15T06:30:00Z");
    private static final int MB = 1024 * 1024;

    private JwtService jwt;
    private String token;

    @BeforeEach
    void setUp() {
        jwt = service(SECRET, NOW);
        User user = mock(User.class);
        when(user.getId()).thenReturn(7L);
        when(user.getRole()).thenReturn(User.Role.CUSTOMER);
        when(user.getTokenVersion()).thenReturn(3);
        token = jwt.issue(user, 11L);
    }

    @Test
    void ourOwnTokenIsAcceptedUntilItExpires() {
        assertThat(jwt.parse(token)).contains(new JwtService.TokenClaims(7L, 3, 11L));
        assertThat(service(SECRET, NOW.plus(Duration.ofMinutes(16))).parse(token)).isEmpty();
    }

    @Test
    void aTokenSignedByAnyoneElseOrByNobodyIsRefused() {
        assertThat(service("another-secret-with-more-than-32-characters", NOW).parse(token)).isEmpty();
        assertThat(jwt.parse(Jwts.builder().subject("7").compact())).isEmpty(); // "alg": "none"
        assertThat(jwt.parse("not a token")).isEmpty();
    }

    /**
     * JJWT up to 0.13.0 inflates a compressed encrypted token without a limit, and no fixed release exists yet. That happens
     * after decryption, and we hold no decryption key, so such a token is refused before anything is inflated.
     */
    @Test
    void aTokenThatInflatesToALotOfMemoryIsRefusedBeforeItIsInflated() {
        KeyPair keys = Jwts.SIG.RS256.keyPair().build();
        String bomb = Jwts.builder().content(new byte[32 * MB]).compressWith(Jwts.ZIP.GZIP)
                .encryptWith((RSAPublicKey) keys.getPublic(), Jwts.KEY.RSA_OAEP, Jwts.ENC.A256GCM).compact();
        assertThat(bomb.length()).isLessThan(MB);

        // The bomb is real: a server with the decryption key pays for all of it.
        assertThat(allocatedBy(() -> Jwts.parser().decryptWith(keys.getPrivate()).build().parseEncryptedContent(bomb)))
                .isGreaterThan(32L * MB);
        assertThat(allocatedBy(() -> assertThat(jwt.parse(bomb)).isEmpty())).isLessThan(8L * MB);
    }

    private static long allocatedBy(Runnable work) {
        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long before = threads.getCurrentThreadAllocatedBytes();
        work.run();
        return threads.getCurrentThreadAllocatedBytes() - before;
    }

    private static JwtService service(String secret, Instant now) {
        SecurePayProperties props = mock(SecurePayProperties.class, RETURNS_DEEP_STUBS);
        when(props.jwt().secret()).thenReturn(secret);
        when(props.jwt().expirationMinutes()).thenReturn(15L);
        return new JwtService(props, Clock.fixed(now, ZoneOffset.UTC));
    }
}
