package com.securepay.security;

import com.securepay.config.SecurePayProperties;
import com.securepay.model.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;

@Service
public class JwtService {

    /** What we trust from a verified token: who it is for and which session it belongs to. */
    public record TokenClaims(Long userId, int tokenVersion, Long sessionId) {
    }

    private final SecretKey key;
    private final long expirationSeconds;
    private final Clock clock;

    public JwtService(SecurePayProperties props, Clock clock) {
        byte[] secret = props.jwt().secret().getBytes(StandardCharsets.UTF_8);
        if (secret.length < 32) {
            throw new IllegalStateException("securepay.jwt.secret (JWT_SECRET) must be at least 32 characters");
        }
        this.key = Keys.hmacShaKeyFor(secret);
        this.expirationSeconds = props.jwt().expirationMinutes() * 60;
        this.clock = clock;
    }

    public String issue(User user, Long sessionId) {
        Instant now = clock.instant();
        return Jwts.builder()
                .subject(String.valueOf(user.getId()))
                .claim("role", user.getRole().name())
                .claim("tv", user.getTokenVersion())
                .claim("sid", sessionId)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(expirationSeconds)))
                .signWith(key)
                .compact();
    }

    public long expirationSeconds() {
        return expirationSeconds;
    }

    /** Returns the claims if the token is valid, signed by us and not expired. */
    public Optional<TokenClaims> parse(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .clock(() -> Date.from(clock.instant()))
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            Number tv = claims.get("tv", Number.class);
            Number sid = claims.get("sid", Number.class);
            return Optional.of(new TokenClaims(Long.valueOf(claims.getSubject()), tv == null ? 0 : tv.intValue(),
                    sid == null ? null : sid.longValue()));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
