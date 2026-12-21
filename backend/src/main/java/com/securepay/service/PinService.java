package com.securepay.service;

import jakarta.persistence.PersistenceContext;
import jakarta.persistence.LockModeType;
import jakarta.persistence.EntityManager;
import com.securepay.exception.ApiException;
import com.securepay.model.Alert;
import com.securepay.model.User;
import com.securepay.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Payment PIN: a 4-6 digit secret that authorises every outgoing payment, separate from the login password.
 * Three wrong PINs lock payments for 30 minutes. Wrong attempts are committed even though the call fails.
 */
@Service
public class PinService {

    public static final String HEADER = "X-Payment-Pin";
    private static final int PIN_COST = 10;
    private static final int MAX_ATTEMPTS = 3;
    private static final Duration LOCKOUT = Duration.ofMinutes(30);
    /** How long a verified PIN is remembered, so a burst of payments pays for one slow BCrypt check, not one each. */
    static final Duration VERIFIED_TTL = Duration.ofMinutes(10);
    private static final int MAX_REMEMBERED = 100_000;
    private static final Set<String> TOO_EASY = Set.of("1234", "12345", "123456", "4321", "654321", "1212", "2580", "0852");

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final AlertService alerts;
    private final AuditService audit;
    private final Clock clock;
    /** Random per-process key: the remembered values are useless outside this JVM and vanish on restart. */
    private final javax.crypto.spec.SecretKeySpec cacheKey;
    private final Map<Long, Verified> verified = new ConcurrentHashMap<>();

    private record Verified(byte[] mac, Instant expiresAt) {
    }

    private final com.securepay.config.DemoAccounts demoAccounts;
    private final PasswordGuard passwords;
    @PersistenceContext
    private EntityManager em;

    public PinService(UserRepository users, AlertService alerts, AuditService audit, Clock clock,
                      java.security.SecureRandom random, com.securepay.config.DemoAccounts demoAccounts, PasswordGuard passwords) {
        this.users = users;
        this.passwords = passwords;
        this.demoAccounts = demoAccounts;
        // PINs use BCrypt cost 10 (passwords use 12). A PIN has at most a million values, so its real
        // protection is the 3-attempt lockout; cost 12 would add ~200 ms to every payment for little gain.
        // Hashes made at cost 12 still verify, because BCrypt stores the cost inside the hash.
        this.encoder = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(PIN_COST);
        this.alerts = alerts;
        this.audit = audit;
        this.clock = clock;
        byte[] key = new byte[32];
        random.nextBytes(key);
        this.cacheKey = new javax.crypto.spec.SecretKeySpec(key, "HmacSHA256");
    }

    /** Sets or changes the PIN. Always requires the login password, so a stolen session cannot change it. */
    @Transactional(noRollbackFor = ApiException.class)
    public void setPin(Long userId, String pin, String password) {
        User user = user(userId);
        demoAccounts.guard(user, "change the payment PIN");
        passwords.confirm(user, password, "Your password is incorrect");
        if (pin == null || !pin.matches("\\d{4,6}")) {
            throw ApiException.badRequest("The PIN must be 4 to 6 digits");
        }
        if (TOO_EASY.contains(pin) || pin.chars().distinct().count() == 1) {
            throw ApiException.badRequest("That PIN is too easy to guess. Avoid sequences and repeated digits.");
        }
        boolean changing = user.hasPin();
        user.setPinHash(encoder.encode(pin));
        user.setPinFailedAttempts(0);
        user.setPinLockedUntil(null);
        verified.remove(userId);
        alerts.notify(user, changing ? "PIN_CHANGED" : "PIN_SET", changing ? Alert.Severity.WARNING : Alert.Severity.INFO,
                changing ? "Your payment PIN was changed. If this was not you, change your password now."
                        : "Your payment PIN is set. You will enter it to approve every payment.", null);
        audit.log(user.getEmail(), changing ? "PIN_CHANGED" : "PIN_SET", "user:" + userId, null);
    }

    /** Checks the PIN for a payment. Throws if it is missing, wrong or locked. */
    @Transactional(noRollbackFor = ApiException.class)
    public void authorize(Long userId, String pin) {
        User user = user(userId);
        Instant now = clock.instant();
        if (!user.hasPin()) {
            throw new ApiException(HttpStatus.PRECONDITION_REQUIRED, "Set a payment PIN before making payments");
        }
        refuseIfLocked(user, now);
        if (pin == null || pin.isBlank()) {
            throw new ApiException(HttpStatus.PRECONDITION_REQUIRED, "Enter your payment PIN");
        }
        // Fast path: the same PIN was verified against this exact stored hash in the last few minutes.
        // A wrong PIN never matches, so it always goes through BCrypt and counts towards the lockout below;
        // a changed PIN changes the hash, which invalidates the remembered value.
        byte[] mac = mac(userId, pin.trim(), user.getPinHash());
        Verified hit = verified.get(userId);
        if (hit != null && hit.expiresAt().isAfter(now) && java.security.MessageDigest.isEqual(hit.mac(), mac)) {
            if (user.getPinFailedAttempts() != 0) user.setPinFailedAttempts(0);
            return;
        }
        boolean right = encoder.matches(pin.trim(), user.getPinHash());
        // BCrypt ran without a lock. Now one attempt at a time decides on fresh numbers, so 40 guesses sent at
        // once still get only 3 answers before the lock, exactly like 40 guesses sent one by one.
        em.flush();
        em.refresh(user, LockModeType.PESSIMISTIC_WRITE);
        refuseIfLocked(user, now);
        if (!right) {
            verified.remove(userId);
            if (demoAccounts.isShared(user)) throw ApiException.badRequest("Wrong PIN."); // shared demo login: no lockout
            int attempts = user.getPinFailedAttempts() + 1;
            audit.log(user.getEmail(), "PIN_FAILED", "user:" + userId, "attempt=" + attempts);
            if (attempts >= MAX_ATTEMPTS) {
                user.setPinFailedAttempts(0);
                user.setPinLockedUntil(now.plus(LOCKOUT));
                alerts.notify(user, "PIN_LOCKED", Alert.Severity.CRITICAL,
                        "Payments were locked for 30 minutes after " + MAX_ATTEMPTS + " wrong PIN attempts. If this was not you, change your password and PIN.", null);
                throw new ApiException(HttpStatus.LOCKED, "Wrong PIN. Payments are locked for 30 minutes.");
            }
            user.setPinFailedAttempts(attempts);
            throw ApiException.badRequest("Wrong PIN. " + (MAX_ATTEMPTS - attempts) + " attempt(s) left.");
        }
        user.setPinFailedAttempts(0);
        // Re-hash PINs stored with an older cost setting, now that the customer has typed the right one.
        if (!user.getPinHash().startsWith("$2a$" + PIN_COST + "$")) {
            user.setPinHash(encoder.encode(pin.trim()));
            mac = mac(userId, pin.trim(), user.getPinHash());
        }
        if (verified.size() > MAX_REMEMBERED) verified.entrySet().removeIf(e -> !e.getValue().expiresAt().isAfter(now));
        verified.put(userId, new Verified(mac, now.plus(VERIFIED_TTL)));
    }

    private static void refuseIfLocked(User user, Instant now) {
        if (user.getPinLockedUntil() != null && user.getPinLockedUntil().isAfter(now)) {
            long minutes = Math.max(1, Duration.between(now, user.getPinLockedUntil()).toMinutes() + 1);
            throw new ApiException(HttpStatus.LOCKED,
                    "Payments are locked after too many wrong PINs. Try again in about " + minutes + " minute(s).");
        }
    }

    private byte[] mac(Long userId, String pin, String pinHash) {
        try {
            javax.crypto.Mac hmac = javax.crypto.Mac.getInstance("HmacSHA256");
            hmac.init(cacheKey);
            return hmac.doFinal((userId + ":" + pinHash + ":" + pin).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    private User user(Long userId) {
        return users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
    }

    /** Forget every remembered PIN (demo reset). */
    public void forgetAll() {
        verified.clear();
    }
}
