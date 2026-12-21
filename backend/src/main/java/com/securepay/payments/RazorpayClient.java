package com.securepay.payments;

import com.fasterxml.jackson.databind.JsonNode;
import com.securepay.config.SecurePayProperties;
import com.securepay.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;

/**
 * The three Razorpay calls SecurePay needs (create an order, read a payment, capture it), plus signature checks.
 * Test mode only: StartupChecks refuses to start with a live key.
 */
@Component
public class RazorpayClient {

    /** What Razorpay says about one payment. status: created, authorized, captured, refunded or failed. */
    public record Payment(String id, String orderId, long amountPaise, String currency, String status, String error) {
    }

    private final SecurePayProperties.Razorpay config;
    private final RestClient http;

    public RazorpayClient(SecurePayProperties props) {
        this.config = props.razorpay();
        SimpleClientHttpRequestFactory timeouts = new SimpleClientHttpRequestFactory();
        timeouts.setConnectTimeout(Duration.ofSeconds(5));
        timeouts.setReadTimeout(Duration.ofSeconds(15));
        this.http = RestClient.builder().baseUrl(config.apiUrl()).requestFactory(timeouts)
                .defaultHeaders(h -> h.setBasicAuth(config.keyId(), config.keySecret())).build();
    }

    public boolean enabled() {
        return config.enabled();
    }

    public String keyId() {
        return config.keyId();
    }

    public String createOrder(long amountPaise, String currency, String receipt) {
        JsonNode order = call(() -> http.post().uri("/v1/orders").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("amount", amountPaise, "currency", currency, "receipt", receipt))
                .retrieve().body(JsonNode.class));
        return order.path("id").asText();
    }

    public Payment payment(String paymentId) {
        return toPayment(call(() -> http.get().uri("/v1/payments/{id}", paymentId).retrieve().body(JsonNode.class)));
    }

    /** Orders created by SecurePay normally capture automatically; this covers accounts set to manual capture. */
    public Payment capture(String paymentId, long amountPaise, String currency) {
        return toPayment(call(() -> http.post().uri("/v1/payments/{id}/capture", paymentId).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("amount", amountPaise, "currency", currency)).retrieve().body(JsonNode.class)));
    }

    /** Checkout's handler signature: HMAC-SHA256 of "order_id|payment_id" with the key secret. */
    public boolean checkoutSignatureValid(String orderId, String paymentId, String signature) {
        return matches(hmac(config.keySecret(), orderId + "|" + paymentId), signature);
    }

    /** X-Razorpay-Signature: HMAC-SHA256 of the raw request body with the webhook secret. */
    public boolean webhookSignatureValid(byte[] body, String signature) {
        if (config.webhookSecret() == null || config.webhookSecret().isBlank()) return false;
        return matches(hmac(config.webhookSecret(), body), signature);
    }

    static Payment toPayment(JsonNode p) {
        String error = p.path("error_description").isMissingNode() || p.path("error_description").isNull()
                ? null : p.path("error_description").asText();
        return new Payment(p.path("id").asText(), p.path("order_id").asText(null), p.path("amount").asLong(),
                p.path("currency").asText(), p.path("status").asText(), error);
    }

    private static boolean matches(String expected, String given) {
        return given != null && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                given.trim().toLowerCase().getBytes(StandardCharsets.UTF_8));
    }

    private static String hmac(String secret, String text) {
        return hmac(secret, text.getBytes(StandardCharsets.UTF_8));
    }

    static String hmac(String secret, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private interface Call {
        JsonNode run();
    }

    private static JsonNode call(Call c) {
        try {
            JsonNode n = c.run();
            if (n == null) throw new RestClientException("empty answer");
            return n;
        } catch (RestClientException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "The card payment service did not answer. Please try again.");
        }
    }
}
