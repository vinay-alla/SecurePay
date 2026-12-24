package com.securepay.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.ZoneId;
import java.util.List;

/** Typed view of the "securepay.*" settings in application.yml. */
@ConfigurationProperties(prefix = "securepay")
public record SecurePayProperties(
        String timezone,
        boolean demoMode,
        List<String> corsOrigins,
        String metricsToken,
        String redisUrl,
        String appUrl,
        Jwt jwt,
        Security security,
        Seed seed,
        Ml ml,
        Demo demo,
        Mail mail,
        Encryption encryption,
        Razorpay razorpay,
        boolean virtualDeposits) {

    public record Jwt(String secret, long expirationMinutes) {
    }

    public record Security(int maxFailedLogins, int lockoutMinutes, int loginRequestsPerMinute,
                           int apiRequestsPerMinute, int registrationsPerHour, int paymentRequestsPerMinute,
                           int refreshTokenDays, int sessionMaxDays) {
    }

    /** Keys for encrypted database fields; see FieldCipher. */
    public record Encryption(String key, String previousKey) {
    }

    /** Test-mode only: StartupChecks refuses a live key. Blank keys switch card top-ups off. */
    public record Razorpay(String keyId, String keySecret, String webhookSecret, String apiUrl) {

        public boolean enabled() {
            return !keyId.isBlank() && !keySecret.isBlank();
        }
    }

    public record Demo(boolean publicDemo, String resetCron) {
    }

    public record Mail(String from, String resendApiKey, String smtpHost, int smtpPort, String smtpUsername,
                       String smtpPassword, int perRecipientPerHour) {
    }

    public record Seed(boolean enabled, String adminEmail, String adminPassword,
                       String demoEmail, String demoPassword, String demoPin) {
    }

    public record Ml(boolean enabled, String url, int timeoutMs) {
    }

    public ZoneId zone() {
        return ZoneId.of(timezone);
    }
}
