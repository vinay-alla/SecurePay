package com.securepay.service;

import com.securepay.config.DemoAccounts;
import com.securepay.config.SecurePayProperties;
import com.securepay.exception.ApiException;
import com.securepay.model.Alert;
import com.securepay.model.User;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Every password check goes through here: signing in, changing the password or PIN, turning off two-step sign-in.
 * They share one failure counter, so no screen can be used to guess a password without triggering the lockout.
 * Callers need a transaction that commits on ApiException, or failures would not be counted.
 */
@Service
public class PasswordGuard {

    public static final String LOGIN_FAILED = "LOGIN_FAILED";

    @PersistenceContext
    private EntityManager em;

    private final PasswordEncoder encoder;
    private final AlertService alerts;
    private final AuditService audit;
    private final DemoAccounts demoAccounts;
    private final SessionService sessions;
    private final SecurePayProperties.Security limits;
    private final Clock clock;
    private final String nobodysHash;

    public PasswordGuard(PasswordEncoder encoder, AlertService alerts, AuditService audit, DemoAccounts demoAccounts,
                         SessionService sessions, SecurePayProperties props, Clock clock) {
        this.encoder = encoder;
        this.alerts = alerts;
        this.audit = audit;
        this.demoAccounts = demoAccounts;
        this.sessions = sessions;
        this.limits = props.security();
        this.clock = clock;
        this.nobodysHash = encoder.encode("no account has this password");
    }

    /** Takes as long as a real check, so response time does not show which emails have an account, or are locked. */
    public void pretendToCheck(String password) {
        encoder.matches(password, nobodysHash);
    }

    /** For signed-in customers confirming a sensitive change. */
    public void confirm(User user, String password, String wrongMessage) {
        if (!matches(user, password, "PASSWORD_CHECK_FAILED")) throw ApiException.badRequest(wrongMessage);
    }

    /** Checks a password and counts a failure. Throws 423 while the user is locked, even for the right password. */
    public boolean matches(User user, String password, String failureAction) {
        if (user.isLocked(clock.instant())) pretendToCheck(password); // a quick refusal would show the account is locked
        refuseIfLocked(user);
        boolean ok = password != null && encoder.matches(password, user.getPasswordHash());
        // The slow hash above runs without a lock. From here on one attempt at a time decides, on fresh numbers, so a
        // burst of parallel guesses gets exactly as many answers as guesses sent one by one.
        em.flush();
        em.refresh(user, LockModeType.PESSIMISTIC_WRITE);
        refuseIfLocked(user);
        if (ok) {
            user.setFailedLoginAttempts(0);
            user.setLockedUntil(null);
            return true;
        }
        int attempts = user.getFailedLoginAttempts() + 1;
        audit.log(user.getEmail(), failureAction, "user:" + user.getId(), "attempt=" + attempts);
        if (demoAccounts.isShared(user)) return false; // shared public-demo login: a stranger must not lock it for everyone
        if (attempts >= limits.maxFailedLogins()) {
            user.setFailedLoginAttempts(0);
            user.setLockedUntil(clock.instant().plus(Duration.ofMinutes(limits.lockoutMinutes())));
            alerts.notify(user, "ACCOUNT_LOCKED", Alert.Severity.CRITICAL, "Sign-in was locked for " + limits.lockoutMinutes()
                    + " minutes after " + limits.maxFailedLogins() + " failed password attempts.", null);
            audit.log("system", "USER_LOCKED", "user:" + user.getId(), "after " + limits.maxFailedLogins() + " failed passwords");
            // Guessing from inside a session means that session may be stolen, so every session ends.
            if (!LOGIN_FAILED.equals(failureAction)) sessions.revokeAll(user.getId(), "PASSWORD_GUESSING");
        } else {
            user.setFailedLoginAttempts(attempts);
            if (attempts == 3) {
                alerts.notify(user, "FAILED_LOGINS", Alert.Severity.WARNING,
                        "There were 3 unsuccessful password attempts on your account.", null);
            }
        }
        return false;
    }

    private void refuseIfLocked(User user) {
        Instant now = clock.instant();
        if (!user.isLocked(now)) return;
        long minutes = Math.max(1, Duration.between(now, user.getLockedUntil()).toMinutes() + 1);
        throw new ApiException(HttpStatus.LOCKED,
                "Too many failed attempts. Sign-in is locked for about " + minutes + " more minute(s).");
    }
}
