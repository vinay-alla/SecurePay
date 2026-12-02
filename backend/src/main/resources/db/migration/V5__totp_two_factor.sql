-- Authenticator-app (TOTP, RFC 6238) two-step sign-in.
-- totp_secret is AES-GCM encrypted by the application; recovery codes are stored as SHA-256 hashes.
ALTER TABLE users ADD COLUMN totp_secret VARCHAR(255);
ALTER TABLE users ADD COLUMN totp_enabled BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE users ADD COLUMN totp_last_step BIGINT;
ALTER TABLE users ADD COLUMN totp_recovery_codes VARCHAR(1000);
