package com.securepay.service;

import com.securepay.config.SecurePayProperties;
import com.securepay.exception.ApiException;
import com.securepay.model.Alert;
import com.securepay.model.User;
import com.securepay.repository.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * Authenticator-app two-step sign-in (TOTP, RFC 6238: HMAC-SHA1, 30-second steps, 6 digits), compatible with
 * Google Authenticator, Microsoft Authenticator, 1Password and others.
 *
 * <ul>
 *   <li>The shared secret is stored encrypted with AES-256-GCM, under a key derived from the server's JWT secret.</li>
 *   <li>A code is accepted for the current step and one step either side (clock drift), and each step can be used
 *       only once, so a code read over someone's shoulder cannot be replayed.</li>
 *   <li>Eight single-use recovery codes are shown once when TOTP is turned on and stored only as SHA-256 hashes.</li>
 * </ul>
 */
@Service
public class TotpService {

    public static final int STEP_SECONDS = 30;
    private static final int DIGITS = 6;
    private static final int RECOVERY_CODES = 8;
    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    public record Setup(String secret, String otpauthUri) {
    }

    public record Status(boolean enabled, int recoveryCodesLeft) {
    }

    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final AlertService alerts;
    private final AuditService audit;
    private final Clock clock;
    private final SecureRandom random;
    private final SecretKeySpec encryptionKey;

    private final com.securepay.config.DemoAccounts demoAccounts;

    public TotpService(UserRepository users, PasswordEncoder passwords, AlertService alerts, AuditService audit,
                       Clock clock, SecureRandom random, SecurePayProperties props,
                       com.securepay.config.DemoAccounts demoAccounts) {
        this.users = users;
        this.demoAccounts = demoAccounts;
        this.passwords = passwords;
        this.alerts = alerts;
        this.audit = audit;
        this.clock = clock;
        this.random = random;
        this.encryptionKey = new SecretKeySpec(sha256(("totp-secret-key:" + props.jwt().secret())
                .getBytes(StandardCharsets.UTF_8)), "AES");
    }

    @Transactional(readOnly = true)
    public Status status(Long userId) {
        User u = user(userId);
        return new Status(u.isTotpEnabled(), recoveryHashes(u).size());
    }

    /** Creates a new secret (not active until confirmed with a code from the app). */
    @Transactional
    public Setup startSetup(Long userId) {
        User u = user(userId);
        demoAccounts.guard(u, "turn on authenticator sign-in");
        if (u.isTotpEnabled()) throw ApiException.badRequest("Authenticator sign-in is already on. Turn it off first to switch apps.");
        byte[] secret = new byte[20];
        random.nextBytes(secret);
        String base32 = base32(secret);
        u.setTotpSecret(encrypt(base32));
        String label = URLEncoder.encode("SecurePay:" + u.getEmail(), StandardCharsets.UTF_8).replace("+", "%20");
        String uri = "otpauth://totp/" + label + "?secret=" + base32 + "&issuer=SecurePay&algorithm=SHA1&digits="
                + DIGITS + "&period=" + STEP_SECONDS;
        return new Setup(base32, uri);
    }

    /** Turns TOTP on once the user proves the app is set up, and returns the recovery codes (shown once). */
    @Transactional(noRollbackFor = ApiException.class)
    public List<String> enable(Long userId, String code) {
        User u = user(userId);
        if (u.isTotpEnabled()) throw ApiException.badRequest("Authenticator sign-in is already on");
        if (u.getTotpSecret() == null) throw ApiException.badRequest("Start the setup first");
        if (!checkCode(u, code)) throw ApiException.badRequest("That code is not right. Check the time on your phone and try the newest code.");
        List<String> codes = new ArrayList<>();
        List<String> hashes = new ArrayList<>();
        for (int i = 0; i < RECOVERY_CODES; i++) {
            String c = recoveryCode();
            codes.add(c);
            hashes.add(hashRecovery(c));
        }
        u.setTotpRecoveryCodes(String.join(",", hashes));
        u.setTotpEnabled(true);
        alerts.notify(u, "TOTP_ENABLED", Alert.Severity.INFO,
                "Authenticator-app sign-in is on. Keep your recovery codes somewhere safe.", null);
        audit.log(u.getEmail(), "TOTP_ENABLED", "user:" + userId, null);
        return codes;
    }

    /** Turning it off needs both the password and a current code (or a recovery code). */
    @Transactional(noRollbackFor = ApiException.class)
    public void disable(Long userId, String password, String code) {
        User u = user(userId);
        if (!u.isTotpEnabled()) throw ApiException.badRequest("Authenticator sign-in is not on");
        if (password == null || !passwords.matches(password, u.getPasswordHash())) throw ApiException.badRequest("Your password is incorrect");
        if (!verify(u, code)) throw ApiException.badRequest("That code is not right");
        u.setTotpEnabled(false);
        u.setTotpSecret(null);
        u.setTotpRecoveryCodes(null);
        u.setTotpLastStep(null);
        alerts.notify(u, "TOTP_DISABLED", Alert.Severity.WARNING,
                "Authenticator-app sign-in was turned off. If this was not you, change your password now.", null);
        audit.log(u.getEmail(), "TOTP_DISABLED", "user:" + userId, null);
    }

    /**
     * Checks a 6-digit authenticator code or a recovery code for a user with TOTP on. A used recovery code is
     * removed; a used time step is remembered so the same code cannot be used twice. Call inside a transaction.
     */
    public boolean verify(User u, String code) {
        if (!u.isTotpEnabled() || code == null) return false;
        String c = code.trim().replace(" ", "");
        if (c.matches("\\d{6}")) return checkCode(u, c);
        List<String> hashes = new ArrayList<>(recoveryHashes(u));
        c = c.toLowerCase();
        if (c.length() == 10 && c.indexOf('-') < 0) c = c.substring(0, 5) + "-" + c.substring(5);
        String h = hashRecovery(c);
        if (hashes.remove(h)) {
            u.setTotpRecoveryCodes(String.join(",", hashes));
            audit.log(u.getEmail(), "TOTP_RECOVERY_CODE_USED", "user:" + u.getId(), "left=" + hashes.size());
            return true;
        }
        return false;
    }

    private boolean checkCode(User u, String code) {
        if (code == null || !code.trim().matches("\\d{6}") || u.getTotpSecret() == null) return false;
        byte[] secret = decodeBase32(decrypt(u.getTotpSecret()));
        long now = clock.instant().getEpochSecond() / STEP_SECONDS;
        for (long step = now - 1; step <= now + 1; step++) {
            if (u.getTotpLastStep() != null && step <= u.getTotpLastStep()) continue; // replay
            if (MessageDigest.isEqual(code(secret, step).getBytes(StandardCharsets.UTF_8),
                    code.trim().getBytes(StandardCharsets.UTF_8))) {
                u.setTotpLastStep(step);
                return true;
            }
        }
        return false;
    }

    /** RFC 4226 HOTP value for one counter (RFC 6238 uses the time step as the counter). */
    static String code(byte[] secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] h = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int offset = h[h.length - 1] & 0x0f;
            int binary = ((h[offset] & 0x7f) << 24) | ((h[offset + 1] & 0xff) << 16)
                    | ((h[offset + 2] & 0xff) << 8) | (h[offset + 3] & 0xff);
            return String.format("%0" + DIGITS + "d", binary % 1_000_000);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ helpers

    private List<String> recoveryHashes(User u) {
        String s = u.getTotpRecoveryCodes();
        return s == null || s.isBlank() ? List.of() : Arrays.asList(s.split(","));
    }

    private String recoveryCode() {
        String alphabet = "abcdefghjkmnpqrstuvwxyz23456789"; // no look-alike characters
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            if (i == 5) sb.append('-');
            sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }
        return sb.toString();
    }

    private static String hashRecovery(String code) {
        return HexFormat.of().formatHex(sha256(("recovery:" + code).getBytes(StandardCharsets.UTF_8)));
    }

    static String base32(byte[] data) {
        StringBuilder sb = new StringBuilder();
        int buffer = 0, bits = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xff);
            bits += 8;
            while (bits >= 5) {
                sb.append(BASE32.charAt((buffer >> (bits - 5)) & 31));
                bits -= 5;
            }
        }
        if (bits > 0) sb.append(BASE32.charAt((buffer << (5 - bits)) & 31));
        return sb.toString();
    }

    static byte[] decodeBase32(String s) {
        ByteBuffer out = ByteBuffer.allocate(s.length() * 5 / 8);
        int buffer = 0, bits = 0;
        for (char c : s.toUpperCase().toCharArray()) {
            int v = BASE32.indexOf(c);
            if (v < 0) continue;
            buffer = (buffer << 5) | v;
            bits += 5;
            if (bits >= 8) {
                out.put((byte) (buffer >> (bits - 8)));
                bits -= 8;
            }
        }
        return Arrays.copyOf(out.array(), out.position());
    }

    private String encrypt(String plain) {
        try {
            byte[] iv = new byte[12];
            random.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, encryptionKey, new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            var out = new java.io.ByteArrayOutputStream();
            out.writeBytes(iv);
            out.writeBytes(ct);
            return Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private String decrypt(String stored) {
        try {
            byte[] all = Base64.getDecoder().decode(stored);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, encryptionKey, new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not decrypt the authenticator secret (was JWT_SECRET changed?)", e);
        }
    }

    private static byte[] sha256(byte[] in) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(in);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private User user(Long id) {
        return users.findById(id).orElseThrow(() -> ApiException.notFound("User not found"));
    }
}
