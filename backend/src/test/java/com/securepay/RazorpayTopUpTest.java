package com.securepay;

import com.securepay.dto.AuthDtos.ClientInfo;
import com.securepay.dto.AuthDtos.RegisterRequest;
import com.securepay.exception.ApiException;
import com.securepay.model.TopUp;
import com.securepay.payments.TopUpService;
import com.securepay.payments.TopUpService.TopUpView;
import com.securepay.repository.AccountRepository;
import com.securepay.repository.TopUpRepository;
import com.securepay.service.AuthService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Card top-ups against a stand-in for Razorpay's API, so no network or real keys are needed. */
@SpringBootTest(properties = {"securepay.scheduler.enabled=false", TestClockConfig.IN_MEMORY_DB})
@AutoConfigureMockMvc
@Import(TestClockConfig.class)
class RazorpayTopUpTest {

    private static final String KEY_SECRET = "test_key_secret";
    private static final String WEBHOOK_SECRET = "test_webhook_secret";

    /** Razorpay's side: orders it created and the payments made against them (id -> JSON). */
    private static final Map<String, String> PAYMENTS = new ConcurrentHashMap<>();
    private static final AtomicInteger ORDERS = new AtomicInteger();
    private static final HttpServer RAZORPAY = startStub();

    @DynamicPropertySource
    static void razorpay(DynamicPropertyRegistry r) {
        r.add("securepay.razorpay.key-id", () -> "rzp_test_stub");
        r.add("securepay.razorpay.key-secret", () -> KEY_SECRET);
        r.add("securepay.razorpay.webhook-secret", () -> WEBHOOK_SECRET);
        r.add("securepay.razorpay.api-url", () -> "http://127.0.0.1:" + RAZORPAY.getAddress().getPort());
    }

    @Autowired TopUpService topups;
    @Autowired TopUpRepository topupRows;
    @Autowired AuthService auth;
    @Autowired AccountRepository accounts;
    @Autowired MockMvc mvc;

    private Long user;
    private Long account;

    @BeforeEach
    void customer() {
        String email = "topup-" + UUID.randomUUID() + "@test.local";
        user = auth.register(new RegisterRequest("Top Up", email, "Test@12345"), new ClientInfo("127.0.0.1", "JUnit", "d1")).user().id();
        account = accounts.findByUserIdOrderByIdAsc(user).get(0).getId();
    }

    @AfterAll
    static void stop() {
        RAZORPAY.stop(0);
    }

    @Test
    void aCapturedPaymentIsCreditedOnceHoweverOftenItIsReported() throws Exception {
        TopUpView t = topups.start(user, UUID.randomUUID().toString(), account, new BigDecimal("500.00"));
        assertThat(t.orderId()).startsWith("order_");
        String pay = pay(t.orderId(), 50000, "captured");

        TopUpView done = topups.confirm(user, t.id(), t.orderId(), pay, sign(t.orderId() + "|" + pay, KEY_SECRET));
        assertThat(done.status()).isEqualTo("PAID");
        assertThat(balance()).isEqualTo(50000);

        // The browser retries, then Razorpay's webhook arrives, then Razorpay retries the webhook.
        topups.confirm(user, t.id(), t.orderId(), pay, sign(t.orderId() + "|" + pay, KEY_SECRET));
        byte[] event = event("evt_" + pay, "payment.captured", t.orderId(), pay);
        assertThat(topups.webhook(event, sign(event, WEBHOOK_SECRET), "evt_" + pay)).isEqualTo("processed");
        assertThat(topups.webhook(event, sign(event, WEBHOOK_SECRET), "evt_" + pay)).isEqualTo("duplicate");
        assertThat(balance()).isEqualTo(50000);
    }

    @Test
    void theSameIdempotencyKeyReturnsTheSameOrder() {
        String key = UUID.randomUUID().toString();
        TopUpView a = topups.start(user, key, account, new BigDecimal("100.00"));
        TopUpView b = topups.start(user, key, account, new BigDecimal("100.00"));
        assertThat(b.orderId()).isEqualTo(a.orderId());
        assertThatThrownBy(() -> topups.start(user, key, account, new BigDecimal("999.00")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus().value()).isEqualTo(409));
    }

    @Test
    void aForgedSignatureOrAWrongAmountNeverCredits() {
        TopUpView t = topups.start(user, UUID.randomUUID().toString(), account, new BigDecimal("2000.00"));
        String pay = pay(t.orderId(), 200000, "captured");
        assertThatThrownBy(() -> topups.confirm(user, t.id(), t.orderId(), pay, sign(t.orderId() + "|" + pay, "guessed-secret")))
                .isInstanceOf(ApiException.class);

        // A real, captured payment, but for ₹1 against a ₹2000 order.
        TopUpView cheap = topups.start(user, UUID.randomUUID().toString(), account, new BigDecimal("2000.00"));
        String one = pay(cheap.orderId(), 100, "captured");
        assertThat(topups.confirm(user, cheap.id(), cheap.orderId(), one, sign(cheap.orderId() + "|" + one, KEY_SECRET)).status())
                .isEqualTo("FAILED");
        assertThat(balance()).isZero();
    }

    @Test
    void aWebhookAloneCreditsWhenTheBrowserClosedEarly() throws Exception {
        TopUpView t = topups.start(user, UUID.randomUUID().toString(), account, new BigDecimal("300.00"));
        String pay = pay(t.orderId(), 30000, "authorized"); // manual capture: SecurePay captures it
        byte[] event = event("evt_" + pay, "payment.authorized", t.orderId(), pay);

        mvc.perform(post("/api/webhooks/razorpay").contentType(MediaType.APPLICATION_JSON).content(event)
                        .header("X-Razorpay-Signature", sign(event, "not-the-secret")).header("X-Razorpay-Event-Id", "evt_" + pay))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/webhooks/razorpay").contentType(MediaType.APPLICATION_JSON).content(event)
                        .header("X-Razorpay-Signature", sign(event, WEBHOOK_SECRET)).header("X-Razorpay-Event-Id", "evt_" + pay))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("processed"));
        assertThat(topupRows.findById(t.id()).orElseThrow().getStatus()).isEqualTo(TopUp.Status.PAID);
        assertThat(balance()).isEqualTo(30000);
    }

    @Test
    void theBrowserAndTheWebhookRacingStillCreditOnce() throws Exception {
        TopUpView t = topups.start(user, UUID.randomUUID().toString(), account, new BigDecimal("750.00"));
        String pay = pay(t.orderId(), 75000, "captured");
        String sig = sign(t.orderId() + "|" + pay, KEY_SECRET);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> all = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            int n = i;
            all.add(pool.submit(() -> {
                go.await();
                if (n % 2 == 0) return topups.confirm(user, t.id(), t.orderId(), pay, sig);
                byte[] event = event("evt_race_" + n, "payment.captured", t.orderId(), pay);
                return topups.webhook(event, sign(event, WEBHOOK_SECRET), "evt_race_" + n);
            }));
        }
        go.countDown();
        for (Future<?> f : all) f.get();
        pool.shutdown();
        assertThat(balance()).isEqualTo(75000);
    }

    // ------------------------------------------------------------------ helpers

    private long balance() {
        return accounts.findById(account).orElseThrow().getBalancePaise();
    }

    private static String pay(String orderId, long amountPaise, String status) {
        String id = "pay_" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
        PAYMENTS.put(id, "{\"id\":\"%s\",\"order_id\":\"%s\",\"amount\":%d,\"currency\":\"INR\",\"status\":\"%s\"}"
                .formatted(id, orderId, amountPaise, status));
        return id;
    }

    private static byte[] event(String id, String type, String orderId, String paymentId) {
        return ("{\"entity\":\"event\",\"event\":\"" + type + "\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"" + paymentId
                + "\",\"order_id\":\"" + orderId + "\"}}},\"id\":\"" + id + "\"}").getBytes(StandardCharsets.UTF_8);
    }

    private static String sign(String text, String secret) {
        return sign(text.getBytes(StandardCharsets.UTF_8), secret);
    }

    private static String sign(byte[] data, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpServer startStub() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/v1/orders", ex -> reply(ex, "{\"id\":\"order_" + ORDERS.incrementAndGet() + "_" + UUID.randomUUID()
                    .toString().substring(0, 8) + "\",\"status\":\"created\"}"));
            s.createContext("/v1/payments/", ex -> {
                String[] parts = ex.getRequestURI().getPath().split("/");
                String id = parts[3];
                String p = PAYMENTS.get(id);
                if (p == null) { ex.sendResponseHeaders(404, -1); ex.close(); return; }
                if (parts.length > 4 && "capture".equals(parts[4])) {
                    p = p.replace("\"authorized\"", "\"captured\"");
                    PAYMENTS.put(id, p);
                }
                reply(ex, p);
            });
            s.setExecutor(Executors.newFixedThreadPool(4));
            s.start();
            return s;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void reply(com.sun.net.httpserver.HttpExchange ex, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }
}
