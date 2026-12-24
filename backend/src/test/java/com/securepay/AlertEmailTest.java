package com.securepay;

import com.securepay.dto.AlertDto;
import com.securepay.dto.AuthDtos.ClientInfo;
import com.securepay.dto.AuthDtos.RegisterRequest;
import com.securepay.model.Alert.Severity;
import com.securepay.model.User;
import com.securepay.repository.UserRepository;
import com.securepay.service.AlertService;
import com.securepay.service.AuthService;
import com.securepay.service.MailService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** With mail configured, warnings really arrive by email. The mail server here is a few lines in this file. */
@SpringBootTest(properties = {"securepay.scheduler.enabled=false", "securepay.mail.from=SecurePay <alerts@securepay-test.org>",
        "securepay.mail.smtp-host=127.0.0.1", "securepay.mail.per-recipient-per-hour=3",
        "spring.datasource.url=jdbc:h2:mem:alert-mail;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"})
@Import(TestClockConfig.class)
class AlertEmailTest {

    private static final FakeSmtp SMTP = new FakeSmtp();

    @DynamicPropertySource
    static void smtpPort(DynamicPropertyRegistry registry) {
        registry.add("securepay.mail.smtp-port", SMTP::port);
    }

    @AfterAll
    static void stop() throws IOException {
        SMTP.socket.close();
    }

    @Autowired AlertService alerts;
    @Autowired AuthService auth;
    @Autowired UserRepository users;
    @Autowired MailService mail;
    @Autowired com.securepay.security.RateLimiter limits;
    @Autowired TransactionTemplate tx;

    User user;

    @BeforeEach
    void setUp() {
        user = customer(true);
    }

    @Test
    void warningsAndCriticalAlertsAreEmailedAndMarkedOnlyOnceSent() {
        notify(Severity.WARNING, "A new device signed in");
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(SMTP.to(user.getEmail())).singleElement().asString().contains("A new device signed in").contains("Subject: SecurePay alert");
            assertThat(latest().channels()).isEqualTo("IN_APP,EMAIL");
        });
    }

    @Test
    void everydayNoticesStayInTheApp() {
        notify(Severity.INFO, "You received money");
        assertNothingSent();
        assertThat(latest().channels()).isEqualTo("IN_APP");
    }

    @Test
    void anUnverifiedAddressGetsNoAlerts() {
        user = customer(false); // it may belong to someone else
        notify(Severity.CRITICAL, "Sign-in was locked");
        assertNothingSent();
        assertThat(latest().channels()).isEqualTo("IN_APP");
    }

    @Test
    void nothingIsSentWhenTheChangeIsRolledBack() {
        tx.executeWithoutResult(status -> {
            alerts.notify(user, "TEST", Severity.CRITICAL, "This never happened", null);
            status.setRollbackOnly();
        });
        assertNothingSent();
    }

    @Test
    void manyAlertsAreCappedAndNeverUseUpTheAllowanceForCodes() {
        for (int i = 0; i < 6; i++) notify(Severity.WARNING, "Warning " + i);
        assertThat(mail.deliverCode(user, "sign in", "123456", Duration.ofMinutes(5))).isNull();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(SMTP.to(user.getEmail())).anyMatch(m -> m.contains("123456")));
        assertThat(SMTP.to(user.getEmail()).stream().filter(m -> m.contains("Warning "))).hasSize(3);
    }

    private void notify(Severity severity, String message) {
        tx.executeWithoutResult(status -> alerts.notify(user, "NEW_DEVICE_LOGIN", severity, message, null));
    }

    private AlertDto latest() {
        return alerts.list(user.getId(), 0, 20).items().stream().filter(a -> !a.type().equals("WELCOME")).findFirst().orElseThrow();
    }

    /** Mail leaves in order on one thread, so once a later message has arrived an earlier one would have too. */
    private void assertNothingSent() {
        User other = customer(true);
        mail.deliverCode(other, "check", "654321", Duration.ofMinutes(5));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(SMTP.to(other.getEmail())).isNotEmpty());
        assertThat(SMTP.to(user.getEmail())).isEmpty();
    }

    private User customer(boolean verified) {
        String email = "mail-" + UUID.randomUUID() + "@securepay-test.org";
        Long id = auth.register(new RegisterRequest("Asha", email, "Test@12345"), new ClientInfo("127.0.0.1", "JUnit", "d")).user().id();
        await().atMost(Duration.ofSeconds(10)).until(() -> !SMTP.to(email).isEmpty()); // the "verify your email" code
        SMTP.messages.removeIf(m -> m.contains(email));
        limits.reset();
        return tx.execute(status -> {
            User u = users.findById(id).orElseThrow();
            u.setEmailVerified(verified);
            return u;
        });
    }

    /** Accepts every message on a local port and keeps it. */
    private static final class FakeSmtp {
        final ServerSocket socket;
        final List<String> messages = new CopyOnWriteArrayList<>();

        FakeSmtp() {
            try {
                socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            Thread t = new Thread(this::serve, "fake-smtp");
            t.setDaemon(true);
            t.start();
        }

        int port() {
            return socket.getLocalPort();
        }

        List<String> to(String email) {
            return messages.stream().filter(m -> m.contains("To: " + email)).toList();
        }

        private void serve() {
            while (!socket.isClosed()) {
                try (Socket s = socket.accept();
                     var in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))) {
                    reply(s, "220 fake");
                    for (String line = in.readLine(); line != null; line = in.readLine()) {
                        if (line.equals("DATA")) {
                            reply(s, "354 go on");
                            StringBuilder text = new StringBuilder();
                            for (line = in.readLine(); !line.equals("."); line = in.readLine()) text.append(line).append('\n');
                            messages.add(text.toString());
                        }
                        reply(s, line.startsWith("QUIT") ? "221 bye" : "250 ok");
                    }
                } catch (IOException e) {
                    // the client hung up, or the test is over
                }
            }
        }

        private static void reply(Socket s, String text) throws IOException {
            s.getOutputStream().write((text + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
    }
}
