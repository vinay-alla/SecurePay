package com.securepay.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * At start-up, encrypts any phone number or authenticator secret that is still plain or uses an older key.
 * Does nothing once every row is on the current key.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class FieldEncryptionUpgrade implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(FieldEncryptionUpgrade.class);

    private final JdbcTemplate jdbc;
    private final FieldCipher cipher;

    public FieldEncryptionUpgrade(JdbcTemplate jdbc, FieldCipher cipher) {
        this.jdbc = jdbc;
        this.cipher = cipher;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        String current = cipher.currentPrefix() + "%";
        int changed = 0;
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT id, phone FROM users WHERE phone IS NOT NULL AND phone NOT LIKE ?", current)) {
            String phone = cipher.decrypt((String) row.get("phone"));
            changed += jdbc.update("UPDATE users SET phone = ?, phone_hash = ? WHERE id = ?",
                    cipher.encrypt(phone), cipher.lookupHash(phone), row.get("id"));
        }
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT id, totp_secret FROM users WHERE totp_secret IS NOT NULL AND totp_secret NOT LIKE ?", current)) {
            String secret = cipher.decryptTotpSecret((String) row.get("totp_secret"));
            changed += jdbc.update("UPDATE users SET totp_secret = ? WHERE id = ?", cipher.encrypt(secret), row.get("id"));
        }
        if (changed > 0) log.info("Encrypted {} database field(s) with the current key", changed);
    }
}
