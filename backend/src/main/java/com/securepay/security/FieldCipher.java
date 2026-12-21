package com.securepay.security;

import com.securepay.config.SecurePayProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * Encrypts single database fields with AES-256-GCM. Stored as {@code enc:<key id>:<base64 iv + ciphertext>}.
 * <p>
 * The key comes from DATA_ENCRYPTION_KEY. To rotate it, move the old value to DATA_ENCRYPTION_PREVIOUS_KEY: both can
 * be read, everything new uses the current one, and {@link FieldEncryptionUpgrade} re-encrypts old rows at start-up.
 * Without DATA_ENCRYPTION_KEY the key is derived from JWT_SECRET, which keeps local development free of setup.
 */
@Component
public class FieldCipher {

    private static final String PREFIX = "enc:";

    private record Key(String id, SecretKeySpec aes, SecretKeySpec mac) {
    }

    private final List<Key> keys = new ArrayList<>(); // the first one encrypts, all of them can decrypt
    private final SecretKeySpec oldTotpKey;
    private final SecureRandom random;

    public FieldCipher(SecurePayProperties props, SecureRandom random) {
        this.random = random;
        String jwt = props.jwt().secret();
        String current = props.encryption().key();
        String previous = props.encryption().previousKey();
        if (current != null && !current.isBlank()) keys.add(key(current));
        if (previous != null && !previous.isBlank()) keys.add(key(previous));
        keys.add(key("from-jwt-secret:" + jwt));
        // Authenticator secrets saved before this class existed: no prefix, and their own key derivation.
        this.oldTotpKey = new SecretKeySpec(sha256("totp-secret-key:" + jwt), "AES");
    }

    private static final int MAX_PLAIN_CHARS = 4096;

    public String encrypt(String plain) {
        if (plain == null) return null;
        // Only short values (phone numbers, TOTP secrets) are encrypted; a cap keeps buffer sizes far from overflow.
        if (plain.length() > MAX_PLAIN_CHARS) throw new IllegalArgumentException("Value too long to encrypt");
        Key key = keys.get(0);
        byte[] iv = new byte[12];
        random.nextBytes(iv);
        byte[] ct = run(Cipher.ENCRYPT_MODE, key.aes(), iv, plain.getBytes(StandardCharsets.UTF_8));
        byte[] out = ByteBuffer.allocate(Math.addExact(iv.length, ct.length)).put(iv).put(ct).array();
        return PREFIX + key.id() + ":" + Base64.getEncoder().encodeToString(out);
    }

    /** Also accepts text that was never encrypted and returns it unchanged. */
    public String decrypt(String stored) {
        if (stored == null || !stored.startsWith(PREFIX)) return stored;
        String[] parts = stored.split(":", 3);
        Key key = keys.stream().filter(k -> k.id().equals(parts[1])).findFirst().orElseThrow(() -> new IllegalStateException(
                "No key for encrypted data (key id " + parts[1] + "). Was DATA_ENCRYPTION_KEY or JWT_SECRET changed?"));
        return open(key.aes(), parts[2]);
    }

    /** An authenticator secret in either the current or the pre-prefix format. */
    public String decryptTotpSecret(String stored) {
        return stored.startsWith(PREFIX) ? decrypt(stored) : open(oldTotpKey, stored);
    }

    public String currentPrefix() {
        return PREFIX + keys.get(0).id() + ":";
    }

    /** A keyed hash for exact look-ups on an encrypted value. Useless to anyone without the key. */
    public String lookupHash(String value) {
        if (value == null) return null;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(keys.get(0).mac());
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Key key(String material) {
        return new Key(HexFormat.of().formatHex(sha256("id:" + material)).substring(0, 8),
                new SecretKeySpec(sha256("field-encryption:" + material), "AES"),
                new SecretKeySpec(sha256("field-lookup:" + material), "HmacSHA256"));
    }

    private static String open(SecretKeySpec key, String base64) {
        byte[] all = Base64.getDecoder().decode(base64);
        return new String(run(Cipher.DECRYPT_MODE, key, Arrays.copyOf(all, 12), Arrays.copyOfRange(all, 12, all.length)),
                StandardCharsets.UTF_8);
    }

    private static byte[] run(int mode, SecretKeySpec key, byte[] iv, byte[] input) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(mode, key, new GCMParameterSpec(128, iv));
            return c.doFinal(input);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Could not " + (mode == Cipher.ENCRYPT_MODE ? "encrypt" : "decrypt")
                    + " a database field (was JWT_SECRET or DATA_ENCRYPTION_KEY changed?)", e);
        }
    }

    private static byte[] sha256(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
