package com.securepay.service;

import com.securepay.exception.ApiException;
import com.securepay.model.User;
import com.securepay.model.VerificationCode;
import com.securepay.repository.VerificationCodeRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.function.BiPredicate;

/**
 * Issues and checks 6-digit one-time codes. Each code is bound to a random 32-byte "challenge" the client
 * must send back, is stored only as a SHA-256 hash, expires, allows 5 attempts and can be used once.
 */
@Service
public class CodeService {

    public static final int MAX_ATTEMPTS = 5;

    public record Issued(String challenge, String code) {
    }

    private final VerificationCodeRepository repo;
    private final SecureRandom random;
    private final Clock clock;

    public CodeService(VerificationCodeRepository repo, SecureRandom random, Clock clock) {
        this.repo = repo;
        this.random = random;
        this.clock = clock;
    }

    /** Invalidates older codes for the same purpose, then issues a new one. Call inside a transaction. */
    public Issued issue(User user, VerificationCode.Purpose purpose, Duration ttl) {
        repo.invalidateAll(user.getId(), purpose);
        Instant now = clock.instant();
        String challenge = randomToken();
        String code = String.format("%06d", random.nextInt(1_000_000));
        repo.save(new VerificationCode(user, purpose, challenge, hash(challenge, code), now.plus(ttl), now));
        return new Issued(challenge, code);
    }

    /** A random challenge that matches no code, so callers cannot tell whether an email exists. */
    public String decoyChallenge() {
        return randomToken();
    }

    /**
     * Returns the user if the code is right. Wrong codes count as attempts and are committed by callers
     * that use noRollbackFor = ApiException.class.
     */
    public User verify(String challenge, String code, VerificationCode.Purpose purpose) {
        return verify(challenge, purpose, (vc, user) -> MessageDigest.isEqual(
                vc.getCodeHash().getBytes(StandardCharsets.UTF_8),
                hash(challenge, code == null ? "" : code.trim()).getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * Same rules (challenge, purpose, expiry, 5 attempts, single use), but the caller decides whether the code is
     * right: used for authenticator-app sign-in, where the code comes from the app rather than from this service.
     */
    public User verify(String challenge, VerificationCode.Purpose purpose, BiPredicate<VerificationCode, User> check) {
        Optional<VerificationCode> found = challenge == null ? Optional.empty() : repo.findByChallenge(challenge);
        VerificationCode vc = found.filter(v -> v.getPurpose() == purpose)
                .orElseThrow(() -> ApiException.badRequest("This code is invalid or has expired. Request a new one."));
        if (vc.isUsed() || clock.instant().isAfter(vc.getExpiresAt()) || vc.getAttempts() >= MAX_ATTEMPTS) {
            throw ApiException.badRequest("This code is invalid or has expired. Request a new one.");
        }
        if (!check.test(vc, vc.getUser())) {
            vc.setAttempts(vc.getAttempts() + 1);
            int left = MAX_ATTEMPTS - vc.getAttempts();
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    left > 0 ? "Incorrect code. " + left + " attempt(s) left." : "Too many incorrect codes. Request a new one.");
        }
        vc.setUsed(true);
        return vc.getUser();
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    static String hash(String challenge, String code) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((challenge + ":" + code).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
