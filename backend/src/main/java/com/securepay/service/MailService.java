package com.securepay.service;

import com.securepay.config.SecurePayProperties;
import com.securepay.model.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Delivers one-time codes and security alerts by email, through the Resend HTTP API (RESEND_API_KEY) or any SMTP server (SMTP_HOST).
 *
 * <p>Without mail settings, codes are shown on screen in demo mode, as before. Even with mail configured, an
 * address on a reserved test domain (RFC 2606/6761: .local, .test, .example, .invalid) can never receive mail,
 * so the seeded demo accounts keep working on a public demo. Mail is sent on a background thread so a slow mail
 * provider never slows a payment, and each address gets at most a few emails per hour, so a public demo cannot
 * be used to flood someone's inbox.
 */
@Service
public class MailService {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);
    private static final List<String> RESERVED_TLDS = List.of(".local", ".test", ".example", ".invalid", ".localhost");

    private record Window(long hour, int count) {
    }

    private final SecurePayProperties.Mail mail;
    private final boolean demoMode;
    private final Clock clock;
    private final RestClient resend;
    private final JavaMailSenderImpl smtp;
    private final ExecutorService sender = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "mail-sender");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, Window> perRecipient = new ConcurrentHashMap<>();

    public MailService(SecurePayProperties props, Clock clock) {
        this.mail = props.mail();
        this.demoMode = props.demoMode();
        this.clock = clock;
        if (!blank(mail.resendApiKey())) {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(5000);
            factory.setReadTimeout(10000);
            this.resend = RestClient.builder().baseUrl("https://api.resend.com").requestFactory(factory)
                    .defaultHeader("Authorization", "Bearer " + mail.resendApiKey()).build();
        } else {
            this.resend = null;
        }
        if (resend == null && !blank(mail.smtpHost())) {
            JavaMailSenderImpl s = new JavaMailSenderImpl();
            s.setHost(mail.smtpHost());
            s.setPort(mail.smtpPort());
            s.setUsername(blank(mail.smtpUsername()) ? null : mail.smtpUsername());
            s.setPassword(blank(mail.smtpPassword()) ? null : mail.smtpPassword());
            var p = s.getJavaMailProperties();
            p.put("mail.smtp.auth", String.valueOf(!blank(mail.smtpUsername())));
            p.put("mail.smtp.starttls.enable", "true");
            p.put("mail.smtp.connectiontimeout", "5000");
            p.put("mail.smtp.timeout", "10000");
            // Introduce ourselves with the sender's domain. By default the library looks up this computer's network name
            // for every message, which can take seconds, and puts it into the message id.
            if (!blank(mail.from())) {
                String address = mail.from().replaceAll(".*<|>.*", "").trim();
                p.put("mail.from", address);
                p.put("mail.smtp.localhost", address.substring(address.indexOf('@') + 1));
            }
            this.smtp = s;
        } else {
            this.smtp = null;
        }
    }

    /** True when codes are really emailed (a provider and a sender address are configured). */
    public boolean enabled() {
        return !blank(mail.from()) && (resend != null || smtp != null);
    }

    public String provider() {
        return !enabled() ? "none" : resend != null ? "resend" : "smtp";
    }

    static boolean deliverable(String email) {
        if (email == null || !email.contains("@")) return false;
        String domain = email.substring(email.lastIndexOf('@') + 1).toLowerCase(Locale.ROOT);
        return RESERVED_TLDS.stream().noneMatch(tld -> domain.endsWith(tld) || domain.equals(tld.substring(1)));
    }

    /**
     * Sends a one-time code to the user. Returns the code itself when it has to be shown on screen instead
     * (no mail configured or an undeliverable test address, and demo mode is on), otherwise null.
     */
    public String deliverCode(User user, String purpose, String code, Duration validFor) {
        if (reaches(user.getEmail())) {
            String subject = "Your SecurePay code: " + purpose;
            String text = "Hi " + user.getFullName() + ",\n\n"
                    + "Your SecurePay code to " + purpose + " is:\n\n    " + code + "\n\n"
                    + "It expires in " + validFor.toMinutes() + " minutes and can be used once.\n"
                    + "SecurePay will never call or message you to ask for this code. If you did not request it, "
                    + "change your password.\n\n- SecurePay (a portfolio demo; all money is virtual)";
            send(user.getEmail(), user.getEmail(), subject, text, () -> { });
            return null;
        }
        return demoMode ? code : null;
    }

    /** True when mail is configured and this address can receive it. */
    public boolean reaches(String email) {
        return enabled() && deliverable(email);
    }

    /**
     * Emails a security alert; onSent runs once the provider has accepted it. Alerts have their own hourly allowance, so a
     * burst of them can never use up the one for sign-in codes. No links, so customers learn not to expect any.
     */
    void sendAlert(String email, String name, String type, String message, Runnable onSent) {
        String topic = type.replace('_', ' ').toLowerCase(Locale.ROOT);
        send("alert:" + email, email, "SecurePay alert: " + topic, "Hi " + name + ",\n\n" + message + "\n\n"
                + "You can see this and all other alerts in SecurePay under Notifications. We never ask for your password, PIN or "
                + "codes by email.\n\n- SecurePay (a portfolio demo; all money is virtual)", onSent);
    }

    private void send(String allowance, String to, String subject, String text, Runnable onSent) {
        if (!allow(allowance)) {
            log.warn("Mail to {} skipped: per-recipient hourly limit reached", mask(to));
            return;
        }
        sender.submit(() -> {
            try {
                if (resend != null) {
                    resend.post().uri("/emails").contentType(MediaType.APPLICATION_JSON)
                            .body(Map.of("from", mail.from(), "to", List.of(to), "subject", subject, "text", text))
                            .retrieve().toBodilessEntity();
                } else {
                    SimpleMailMessage m = new SimpleMailMessage();
                    m.setFrom(mail.from());
                    m.setTo(to);
                    m.setSubject(subject);
                    m.setText(text);
                    smtp.send(m);
                }
                log.info("Sent '{}' to {} via {}", subject.replaceAll("\\d{6}", "******"), mask(to), provider());
                onSent.run();
            } catch (Exception e) {
                log.error("Could not send mail to {} via {}: {}", mask(to), provider(), e.getMessage());
            }
        });
    }

    private boolean allow(String allowance) {
        long hour = clock.millis() / 3_600_000;
        Window w = perRecipient.compute(allowance.toLowerCase(Locale.ROOT), (k, old) ->
                old == null || old.hour() != hour ? new Window(hour, 1) : new Window(hour, old.count() + 1));
        if (perRecipient.size() > 10_000) perRecipient.entrySet().removeIf(e -> e.getValue().hour() != hour);
        return w.count() <= mail.perRecipientPerHour();
    }

    /** Clears the per-recipient counters (demo reset). */
    public void reset() {
        perRecipient.clear();
    }

    private static String mask(String email) {
        int at = email.indexOf('@');
        return at <= 1 ? "***" + email.substring(Math.max(at, 0)) : email.charAt(0) + "***" + email.substring(at);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
