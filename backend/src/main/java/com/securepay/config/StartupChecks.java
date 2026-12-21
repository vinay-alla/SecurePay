package com.securepay.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import java.util.List;

/** Refuses to start with settings that would be unsafe anywhere but a developer's own computer. */
@Component
public class StartupChecks {

    private static final Logger log = LoggerFactory.getLogger(StartupChecks.class);
    /** Parts of secrets printed in this public repository. Anyone could sign their own admin token with those. */
    private static final List<String> PUBLISHED_SECRETS = List.of("dev-only-secret", "replace-with", "change-me", "changeme");
    private static final String DEFAULT_ADMIN_PASSWORD = "Admin@12345";

    public StartupChecks(SecurePayProperties props, Environment env) {
        String razorpayKey = props.razorpay().keyId();
        if (razorpayKey != null && !razorpayKey.isBlank() && !razorpayKey.startsWith("rzp_test_")) {
            throw new IllegalStateException("RAZORPAY_KEY_ID must be a test key (rzp_test_...). SecurePay never takes real money.");
        }
        if (env.acceptsProfiles(Profiles.of("dev"))) return;

        String secret = props.jwt().secret().toLowerCase();
        if (PUBLISHED_SECRETS.stream().anyMatch(secret::contains)) {
            throw new IllegalStateException("JWT_SECRET is missing or still the example value. Set your own (at least 32 "
                    + "random characters): run scripts/new-env.ps1 or scripts/new-env.sh, or use 'openssl rand -base64 48'.");
        }
        if (props.seed().enabled() && DEFAULT_ADMIN_PASSWORD.equals(props.seed().adminPassword()) && !props.demo().publicDemo()) {
            if (!props.demoMode()) {
                throw new IllegalStateException("SECUREPAY_ADMIN_PASSWORD is still the published default. Set your own, or SECUREPAY_SEED=false.");
            }
            log.warn("The admin login uses the password published in the README. Fine on your own computer, not on a network.");
        }
    }
}
