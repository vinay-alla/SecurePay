package com.securepay.service;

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
import java.util.Set;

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
    private static final Set<String> TOO_EASY = Set.of("1234", "12345", "123456", "4321", "654321", "1212", "2580", "0852");

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final AlertService alerts;
    private final AuditService audit;
    private final Clock clock;

    public PinService(UserRepository users, AlertService alerts, AuditService audit, Clock clock) {
        this.users = users;
        // PINs use BCrypt cost 10 (passwords use 12). A PIN has at most a million values, so its real
        // protection is the 3-attempt lockout; cost 12 would add ~200 ms to every payment for little gain.
        // Hashes made at cost 12 still verify, because BCrypt stores the cost inside the hash.
        this.encoder = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(PIN_COST);
        this.alerts = alerts;
        this.audit = audit;
        this.clock = clock;
    }

    /** Sets or changes the PIN. Always requires the login password, so a stolen session cannot change it. */
    @Transactional
    public void setPin(Long userId, String pin, String password) {
        User user = user(userId);
        if (!encoder.matches(password, user.getPasswordHash())) {
            throw ApiException.badRequest("Your password is incorrect");
        }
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
        if (user.getPinLockedUntil() != null && user.getPinLockedUntil().isAfter(now)) {
            long minutes = Math.max(1, Duration.between(now, user.getPinLockedUntil()).toMinutes() + 1);
            throw new ApiException(HttpStatus.LOCKED, "Payments are locked after too many wrong PINs. Try again in about " + minutes + " minute(s).");
        }
        if (pin == null || pin.isBlank()) {
            throw new ApiException(HttpStatus.PRECONDITION_REQUIRED, "Enter your payment PIN");
        }
        if (!encoder.matches(pin.trim(), user.getPinHash())) {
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
        }
    }

    /** For the classic banking endpoints: once a customer has a PIN, every outgoing payment needs it. */
    @Transactional(noRollbackFor = ApiException.class)
    public void requireIfSet(Long userId, String pin) {
        if (user(userId).hasPin()) authorize(userId, pin);
    }

    private User user(Long userId) {
        return users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
    }
}
