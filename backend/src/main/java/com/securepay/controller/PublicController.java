package com.securepay.controller;

import com.securepay.config.DataSeeder;
import com.securepay.config.SecurePayProperties;
import com.securepay.service.DemoResetService;
import com.securepay.service.MailService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/** Unauthenticated settings the sign-in page needs: is this the public demo, how codes are delivered. */
@RestController
@RequestMapping("/api/public")
public class PublicController {

    public record DemoLogin(String label, String email, String password, String pin) {
    }

    public record PublicConfig(boolean publicDemo, boolean codesOnScreen, String emailDelivery, Instant nextResetAt,
                               List<DemoLogin> demoLogins) {
    }

    private final SecurePayProperties props;
    private final MailService mail;
    private final DemoResetService demoReset;

    public PublicController(SecurePayProperties props, MailService mail, DemoResetService demoReset) {
        this.props = props;
        this.mail = mail;
        this.demoReset = demoReset;
    }

    @GetMapping("/config")
    public PublicConfig config() {
        boolean publicDemo = props.demo().publicDemo();
        var seed = props.seed();
        // The demo logins are only published on a deliberately public demo, where they are meant to be shared.
        List<DemoLogin> logins = publicDemo && seed.enabled() ? List.of(
                new DemoLogin("Customer", seed.demoEmail(), seed.demoPassword(), seed.demoPin()),
                new DemoLogin("Fraud analyst (admin)", seed.adminEmail(), seed.adminPassword(), null),
                new DemoLogin("Second analyst", DataSeeder.ANALYST_EMAIL, seed.adminPassword(), null)) : List.of();
        return new PublicConfig(publicDemo, props.demoMode() && !mail.enabled(), mail.provider(),
                demoReset.nextReset(), logins);
    }
}
