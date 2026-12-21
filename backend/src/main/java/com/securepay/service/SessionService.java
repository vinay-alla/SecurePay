package com.securepay.service;

import com.securepay.config.DemoAccounts;
import com.securepay.config.SecurePayProperties;
import com.securepay.dto.AuthDtos.ClientInfo;
import com.securepay.dto.AuthDtos.SessionDto;
import com.securepay.exception.ApiException;
import com.securepay.model.Alert;
import com.securepay.model.User;
import com.securepay.model.UserSession;
import com.securepay.repository.UserRepository;
import com.securepay.repository.UserSessionRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * Signed-in browsers and their refresh tokens.
 * <p>
 * Access tokens last minutes. The refresh token that renews them is replaced every time it is used, so a copy stops
 * working as soon as the real browser refreshes. If an old token turns up again, somebody has a copy: the whole
 * session is ended and the customer is warned, because there is no telling which side is the thief.
 */
@Service
public class SessionService {

    /** Two tabs, or a retry after a lost answer, may present the token that was replaced a moment ago. */
    static final Duration GRACE = Duration.ofSeconds(20);

    /** refreshToken is null when the browser should keep the cookie it already has. */
    public record Renewed(User user, Long sessionId, String refreshToken) {
    }

    private final UserSessionRepository sessions;
    private final UserRepository users;
    private final AlertService alerts;
    private final AuditService audit;
    private final DemoAccounts demoAccounts;
    private final SecureRandom random;
    private final Clock clock;
    private final Duration idle;
    private final Duration longest;

    public SessionService(UserSessionRepository sessions, UserRepository users, AlertService alerts, AuditService audit,
                          DemoAccounts demoAccounts, SecureRandom random, Clock clock, SecurePayProperties props) {
        this.sessions = sessions;
        this.users = users;
        this.alerts = alerts;
        this.audit = audit;
        this.demoAccounts = demoAccounts;
        this.random = random;
        this.clock = clock;
        this.idle = Duration.ofDays(props.security().refreshTokenDays());
        this.longest = Duration.ofDays(props.security().sessionMaxDays());
    }

    /** Starts a session after a successful sign-in. Call inside a transaction. */
    public Renewed open(User user, ClientInfo client) {
        Instant now = clock.instant();
        String selector = randomText(16);
        String secret = randomText(32);
        UserSession s = sessions.save(new UserSession(user.getId(), selector, hash(secret),
                DeviceService.normalise(client.deviceId()), shorten(client.userAgent()),
                demoAccounts.visibleIp(client.ipAddress()), now, now.plus(idle)));
        return new Renewed(user, s.getId(), selector + "." + secret);
    }

    /** Swaps a refresh token for a new one. The reuse warning must be saved even though this then throws. */
    @Transactional(noRollbackFor = ApiException.class)
    public Renewed renew(String refreshToken, ClientInfo client) {
        Instant now = clock.instant();
        String[] parts = refreshToken == null ? new String[0] : refreshToken.split("\\.", 2);
        UserSession s = parts.length == 2 ? sessions.findForUpdate(parts[0]).orElse(null) : null;
        if (s == null || !s.isActive(now)) throw ended();
        User user = users.findById(s.getUserId()).filter(u -> u.getStatus() == User.Status.ACTIVE)
                .orElseThrow(SessionService::ended);

        String presented = hash(parts[1]);
        if (same(presented, s.getTokenHash())) {
            String secret = randomText(32);
            Instant limit = s.getCreatedAt().plus(longest);
            Instant expiry = now.plus(idle).isBefore(limit) ? now.plus(idle) : limit;
            s.rotate(hash(secret), demoAccounts.visibleIp(client.ipAddress()), now, expiry);
            return new Renewed(user, s.getId(), parts[0] + "." + secret);
        }
        if (same(presented, s.getPreviousHash()) && !now.isAfter(s.getRotatedAt().plus(GRACE))) {
            return new Renewed(user, s.getId(), null);
        }
        s.revoke("TOKEN_REUSED", now);
        alerts.notify(user, "SESSION_COPIED", Alert.Severity.CRITICAL, "We signed out a browser because an old copy of its "
                + "sign-in was used. If you did not expect this, change your password.", null);
        audit.log(user.getEmail(), "REFRESH_TOKEN_REUSED", "session:" + s.getId(), "session revoked");
        throw ended();
    }

    /** Ends the session a refresh token belongs to. Quietly does nothing for an unknown token. */
    @Transactional
    public void signOut(String refreshToken) {
        if (refreshToken == null || refreshToken.indexOf('.') < 0) return;
        String[] parts = refreshToken.split("\\.", 2);
        sessions.findForUpdate(parts[0])
                .filter(s -> same(hash(parts[1]), s.getTokenHash()) || same(hash(parts[1]), s.getPreviousHash()))
                .ifPresent(s -> {
                    s.revoke("SIGNED_OUT", clock.instant());
                    users.findById(s.getUserId()).ifPresent(u -> audit.log(u.getEmail(), "LOGOUT", "session:" + s.getId(), null));
                });
    }

    /** Call inside a transaction. */
    public void revokeAll(Long userId, String reason) {
        Instant now = clock.instant();
        sessions.findActive(userId, now).forEach(s -> s.revoke(reason, now));
    }

    @Transactional(readOnly = true)
    public List<SessionDto> list(Long userId, Long currentSessionId) {
        return sessions.findActive(userId, clock.instant()).stream().limit(50)
                .map(s -> SessionDto.of(s, currentSessionId)).toList();
    }

    @Transactional
    public void revoke(Long userId, Long sessionId) {
        Instant now = clock.instant();
        UserSession s = sessions.findById(sessionId).filter(x -> x.getUserId().equals(userId) && x.isActive(now))
                .orElseThrow(() -> ApiException.notFound("Session not found"));
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        demoAccounts.guard(user, "sign out other visitors");
        s.revoke("REVOKED_BY_USER", now);
        audit.log(user.getEmail(), "SESSION_REVOKED", "session:" + sessionId, null);
    }

    /** Asked on every request, so a session that was ended stops working at once and not when its token expires. */
    public boolean isActive(Long sessionId, Long userId) {
        return sessionId != null && sessions.findById(sessionId)
                .filter(s -> s.getUserId().equals(userId) && s.isActive(clock.instant())).isPresent();
    }

    /** Background clean-up: rows are kept for 30 days after they expire. */
    @Transactional
    public int deleteOld() {
        return sessions.deleteExpiredBefore(clock.instant().minus(Duration.ofDays(30)));
    }

    private static ApiException ended() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "Your session has ended. Please sign in again.");
    }

    private String randomText(int bytes) {
        byte[] b = new byte[bytes];
        random.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static boolean same(String a, String b) {
        return b != null && MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    /** A plain hash is enough: the secret is 256 random bits, so there is nothing to guess. */
    private static String hash(String secret) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String shorten(String s) {
        return s == null || s.length() <= 255 ? s : s.substring(0, 255);
    }
}
