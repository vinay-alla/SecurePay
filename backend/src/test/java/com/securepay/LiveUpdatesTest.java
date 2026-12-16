package com.securepay;

import com.securepay.dto.AccountDtos.AccountDto;
import com.securepay.dto.AccountDtos.MoneyRequest;
import com.securepay.dto.AuthDtos.AuthResponse;
import com.securepay.dto.AuthDtos.ClientInfo;
import com.securepay.dto.AuthDtos.LoginRequest;
import com.securepay.dto.AuthDtos.RegisterRequest;
import com.securepay.dto.TransactionDtos.TransferRequest;
import com.securepay.live.LiveUpdates;
import com.securepay.model.Alert;
import com.securepay.repository.UserRepository;
import com.securepay.service.AccountService;
import com.securepay.service.AlertService;
import com.securepay.service.AuthService;
import com.securepay.service.DemoResetService;
import com.securepay.service.SimulationService;
import com.securepay.service.TransactionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/** Live updates over a real HTTP connection: who is told what, when, and when the stream must end. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "securepay.scheduler.enabled=false",
        // Own database: one test runs the demo reset, which empties it.
        "spring.datasource.url=jdbc:h2:mem:securepay-live;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
                + "DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"})
@Import(TestClockConfig.class)
class LiveUpdatesTest {

    private static final ClientInfo CLIENT = new ClientInfo("127.0.0.1", "JUnit", "device-registered");

    @LocalServerPort int port;
    @Autowired AuthService auth;
    @Autowired AccountService accounts;
    @Autowired TransactionService transactions;
    @Autowired AlertService alerts;
    @Autowired SimulationService simulations;
    @Autowired DemoResetService demoReset;
    @Autowired UserRepository users;
    @Autowired TransactionTemplate tx;
    @Autowired LiveUpdates live;

    private final HttpClient http = HttpClient.newHttpClient();
    private final List<Listener> open = new ArrayList<>();

    @AfterEach
    void everyClosedStreamIsFreed() throws Exception {
        open.forEach(Listener::close);
        // A closed browser is noticed on the next write to it (at the latest, the 20-second heartbeat).
        await(() -> {
            open.forEach(l -> live.toUser(l.userId, new LiveUpdates.Message("ping", null)));
            return live.count() == 0;
        });
    }

    @Test
    void payeeIsToldAboutMoneyTheMomentItArrivesAndNobodyElseIs() throws Exception {
        AuthResponse alice = register("Alice");
        AuthResponse bob = register("Bob");
        Listener bobStream = listen(bob.token());
        Listener strangerStream = listen(register("Stranger").token());

        pay(alice, bob, "500.00");

        await(() -> bobStream.has("MONEY_RECEIVED") && bobStream.has("\"topic\":\"accounts\"")
                && bobStream.has("\"topic\":\"transactions\""));
        assertThat(bobStream.lines).anyMatch(l -> l.contains("You received ₹500.00 from Alice."));
        // A message sent to the stranger now arrives after anything that had leaked to them earlier.
        notify(strangerStream, "MARKER");
        assertThat(strangerStream.changes()).hasSize(1);
    }

    @Test
    void nothingIsAnnouncedWhenTheTransactionRollsBack() throws Exception {
        Listener stream = listen(register("Rollback").token());

        tx.executeWithoutResult(status -> {
            alerts.notify(users.findById(stream.userId).orElseThrow(), "NEVER_HAPPENED", Alert.Severity.INFO, "x", null);
            status.setRollbackOnly();
        });

        notify(stream, "MARKER");
        assertThat(stream.has("NEVER_HAPPENED")).isFalse();
    }

    @Test
    void analystsSeeNewFraudCasesButNeverTheContentOfCustomerAlerts() throws Exception {
        Listener admin = listen(login("admin@securepay.local", "Admin@12345"));
        Listener customer = listen(register("Watcher").token());

        simulations.run("admin@securepay.local", SimulationService.Scenario.ACCOUNT_TAKEOVER);

        await(() -> admin.has("\"topic\":\"cases\"") && admin.has("\"topic\":\"alerts\""));
        assertThat(admin.changes()).allMatch(l -> l.contains("\"alert\":null"));
        notify(customer, "MARKER");
        assertThat(customer.has("\"topic\":\"cases\"")).isFalse();
    }

    @Test
    void signingOutEverywhereEndsTheStreamAtOnce() throws Exception {
        AuthResponse user = register("Leaver");
        Listener stream = listen(user.token());

        auth.logoutEverywhere(user.user().id());

        assertThat(stream.ended.await(5, TimeUnit.SECONDS)).isTrue(); // well before the 20-second heartbeat
        assertThat(connect(user.token()).statusCode()).isEqualTo(401);
    }

    @Test
    void theDemoResetEndsStreamsOfUsersWhoNoLongerExist() throws Exception {
        Listener stream = listen(register("Visitor").token());

        demoReset.reset();

        assertThat(stream.ended.await(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void aStreamNeedsAToken() throws Exception {
        HttpResponse<Void> res = http.send(HttpRequest.newBuilder(uri()).build(), HttpResponse.BodyHandlers.discarding());
        assertThat(res.statusCode()).isEqualTo(401);
    }

    @Test
    void streamsAreCappedPerAddress() throws Exception {
        String token = register("Tabs").token();
        for (int i = 0; i < LiveUpdates.MAX_STREAMS_PER_IP; i++) listen(token);
        HttpResponse<InputStream> refused = connect(token);
        assertThat(refused.statusCode()).isEqualTo(503);
        assertThat(new String(refused.body().readAllBytes(), StandardCharsets.UTF_8)).contains("Live updates are busy");
    }

    // ---------------------------------------------------------------- helpers

    private final class Listener {
        final List<String> lines = new CopyOnWriteArrayList<>();
        final CountDownLatch ended = new CountDownLatch(1);
        final InputStream body;
        final Long userId;

        Listener(HttpResponse<InputStream> res, Long userId) {
            this.body = res.body();
            this.userId = userId;
            Thread.ofVirtual().start(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                    for (String line; (line = r.readLine()) != null; ) lines.add(line);
                } catch (IOException e) {
                    // closed by the test
                } finally {
                    ended.countDown();
                }
            });
        }

        boolean has(String text) {
            return lines.stream().anyMatch(l -> l.contains(text));
        }

        List<String> changes() {
            return lines.stream().filter(l -> l.startsWith("data:{\"topic\"")).toList();
        }

        void close() {
            try {
                body.close();
            } catch (IOException ignored) {
                // already closed
            }
        }
    }

    /** Opens a stream and waits until the server confirms it, so nothing after this call can be missed. */
    private Listener listen(String token) throws Exception {
        HttpResponse<InputStream> res = connect(token);
        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");
        String claims = new String(java.util.Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
        Long userId = Long.valueOf(claims.replaceAll(".*\"sub\":\"(\\d+)\".*", "$1"));
        Listener l = new Listener(res, userId);
        open.add(l);
        await(() -> l.has("event:ready"));
        return l;
    }

    private void notify(Listener to, String type) throws Exception {
        tx.executeWithoutResult(s -> alerts.notify(users.findById(to.userId).orElseThrow(), type, Alert.Severity.INFO, "x", null));
        await(() -> to.has(type));
    }

    private HttpResponse<InputStream> connect(String token) throws Exception {
        return http.send(HttpRequest.newBuilder(uri()).header("Authorization", "Bearer " + token)
                .timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofInputStream());
    }

    private URI uri() {
        return URI.create("http://localhost:" + port + "/api/live");
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("timed out waiting for a live update").isLessThan(deadline);
            Thread.sleep(50);
        }
    }

    private void pay(AuthResponse from, AuthResponse to, String amount) {
        AccountDto a = accounts.listMine(from.user().id()).getFirst();
        AccountDto b = accounts.listMine(to.user().id()).getFirst();
        transactions.deposit(from.user().id(), UUID.randomUUID().toString(), a.id(), new MoneyRequest(new BigDecimal("10000.00"), null));
        var r = transactions.transfer(from.user().id(), "device-registered", UUID.randomUUID().toString(),
                new TransferRequest(a.id(), b.accountNumber(), new BigDecimal(amount), null, "lunch"));
        assertThat(r.transaction().status()).isEqualTo("COMPLETED");
    }

    private AuthResponse register(String name) {
        return auth.register(new RegisterRequest(name, name.toLowerCase() + "-" + UUID.randomUUID() + "@test.local", "Test@12345"), CLIENT);
    }

    private String login(String email, String password) {
        return auth.login(new LoginRequest(email, password), CLIENT).token();
    }
}
