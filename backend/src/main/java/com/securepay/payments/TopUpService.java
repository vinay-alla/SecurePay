package com.securepay.payments;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.exception.ApiException;
import com.securepay.ledger.Money;
import com.securepay.model.Account;
import com.securepay.model.BankTransaction;
import com.securepay.model.TopUp;
import com.securepay.model.User;
import com.securepay.model.WebhookEvent;
import com.securepay.repository.AccountRepository;
import com.securepay.repository.TopUpRepository;
import com.securepay.repository.UserRepository;
import com.securepay.repository.WebhookEventRepository;
import com.securepay.service.AuditService;
import com.securepay.service.TransactionService;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

/**
 * Adding money by card through Razorpay, in TEST MODE only.
 * <ol>
 *   <li>{@link #start}: SecurePay creates a Razorpay order for the amount; the browser opens Razorpay Checkout.</li>
 *   <li>{@link #confirm}: the browser reports the payment with Razorpay's signature. SecurePay checks the signature,
 *       then asks Razorpay itself whether the payment was captured, for this order and this amount.</li>
 *   <li>{@link #webhook}: Razorpay reports the same payment server-to-server, in case the browser closed first.</li>
 * </ol>
 * Steps 2 and 3 both end in {@link #settle}, which locks the top-up row, so the wallet is credited exactly once.
 * Nothing the browser sends is trusted for the amount: it always comes from the order SecurePay created.
 */
@Service
public class TopUpService {

    public static final long MIN_PAISE = 100;             // ₹1
    public static final long MAX_PAISE = 1_00_000_00;     // ₹1,00,000 per top-up
    private static final String CURRENCY = "INR";
    private static final String PROVIDER = "razorpay";

    public record TopUpView(Long id, Long accountId, BigDecimal amount, String currency, String status, String orderId,
                            String keyId, String failureReason, Long transactionId, Instant createdAt, Instant paidAt) {
        static TopUpView of(TopUp t, String keyId) {
            return new TopUpView(t.getId(), t.getAccountId(), t.getAmount(), t.getCurrency(), t.getStatus().name(),
                    t.getOrderId(), keyId, t.getFailureReason(), t.getTransactionId(), t.getCreatedAt(), t.getPaidAt());
        }
    }

    public record Config(boolean cardTopUps, String keyId, boolean virtualDeposits, BigDecimal min, BigDecimal max) {
    }

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager em;

    private final RazorpayClient razorpay;
    private final TopUpRepository topups;
    private final WebhookEventRepository events;
    private final AccountRepository accounts;
    private final UserRepository users;
    private final TransactionService transactions;
    private final AuditService audit;
    private final ObjectMapper json;
    private final Clock clock;
    private final boolean virtualDeposits;

    public TopUpService(RazorpayClient razorpay, TopUpRepository topups, WebhookEventRepository events,
                        AccountRepository accounts, UserRepository users, TransactionService transactions,
                        AuditService audit, ObjectMapper json, Clock clock,
                        com.securepay.config.SecurePayProperties props) {
        this.razorpay = razorpay;
        this.topups = topups;
        this.events = events;
        this.accounts = accounts;
        this.users = users;
        this.transactions = transactions;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
        this.virtualDeposits = props.virtualDeposits();
    }

    public Config config() {
        return new Config(razorpay.enabled(), razorpay.enabled() ? razorpay.keyId() : null, virtualDeposits,
                Money.toRupees(MIN_PAISE), Money.toRupees(MAX_PAISE));
    }

    /** Creates the Razorpay order. The same Idempotency-Key returns the same order instead of a second one. */
    @Transactional
    public TopUpView start(Long userId, String idemKey, Long accountId, BigDecimal amount) {
        if (!razorpay.enabled()) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Card top-ups are not set up on this server.");
        if (idemKey == null || idemKey.isBlank() || idemKey.length() > 100) throw ApiException.badRequest("A valid Idempotency-Key header is required");
        long paise = Money.toPaise(amount);
        var existing = topups.findByUserIdAndIdempotencyKey(userId, idemKey);
        if (existing.isPresent()) {
            TopUp t = existing.get();
            if (t.getAmountPaise() != paise || !t.getAccountId().equals(accountId)) {
                throw ApiException.conflict("This Idempotency-Key was already used for a different top-up");
            }
            return TopUpView.of(t, razorpay.keyId());
        }
        if (paise < MIN_PAISE || paise > MAX_PAISE) {
            throw ApiException.badRequest("Top-ups must be between " + Money.toRupees(MIN_PAISE) + " and " + Money.toRupees(MAX_PAISE));
        }
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        Account account = accounts.findById(accountId).filter(a -> a.getUser() != null && a.getUser().getId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Account not found"));
        if (account.getStatus() != Account.Status.ACTIVE) throw ApiException.badRequest("Money can only be added to an active account");

        String orderId = razorpay.createOrder(paise, CURRENCY, "sp-" + userId + "-" + shortHash(idemKey));
        TopUp t = topups.save(new TopUp(userId, accountId, paise, CURRENCY, idemKey, orderId, clock.instant()));
        audit.log(user.getEmail(), "TOPUP_STARTED", "order:" + orderId, "amount=" + amount + " account=" + account.getAccountNumber());
        return TopUpView.of(t, razorpay.keyId());
    }

    /** The browser's report after Checkout. A wrong signature is refused before Razorpay is even asked. */
    @Transactional(noRollbackFor = ApiException.class)
    public TopUpView confirm(Long userId, Long topUpId, String orderId, String paymentId, String signature) {
        TopUp t = topups.findById(topUpId).filter(x -> x.getUserId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Top-up not found"));
        if (!t.getOrderId().equals(orderId) || !razorpay.checkoutSignatureValid(orderId, paymentId, signature)) {
            audit.log(users.findById(userId).map(User::getEmail).orElse("?"), "TOPUP_BAD_SIGNATURE", "order:" + t.getOrderId(), null);
            throw ApiException.badRequest("This payment could not be verified.");
        }
        return TopUpView.of(settle(orderId, paymentId), razorpay.keyId());
    }

    /**
     * A Razorpay webhook. Its signature covers the exact bytes received, so the raw body is checked before it is read.
     * Each event is handled once; Razorpay's retries of the same event are acknowledged and ignored.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public String webhook(byte[] body, String signature, String eventIdHeader) {
        if (!razorpay.webhookSignatureValid(body, signature)) {
            audit.log("razorpay", "WEBHOOK_BAD_SIGNATURE", null, null);
            throw ApiException.badRequest("Invalid signature");
        }
        JsonNode event;
        try {
            event = json.readTree(body);
        } catch (IOException e) {
            throw ApiException.badRequest("Invalid JSON");
        }
        String eventId = eventIdHeader != null && !eventIdHeader.isBlank() ? eventIdHeader : "sha256:" + sha256(body);
        String type = event.path("event").asText("");
        if (events.existsByProviderAndEventId(PROVIDER, eventId)) return "duplicate";
        events.saveAndFlush(new WebhookEvent(PROVIDER, eventId, type.length() > 60 ? type.substring(0, 60) : type, clock.instant()));

        JsonNode payment = event.path("payload").path("payment").path("entity");
        String orderId = payment.path("order_id").asText(null);
        String paymentId = payment.path("id").asText(null);
        if (orderId == null || paymentId == null) return "ignored";
        switch (type) {
            case "payment.captured", "payment.authorized", "order.paid" -> settle(orderId, paymentId);
            case "payment.failed" -> topups.findForUpdate(orderId)
                    .ifPresent(t -> t.failed(paymentId, payment.path("error_description").asText("Card payment failed")));
            default -> { return "ignored"; }
        }
        return "processed";
    }

    @Transactional(readOnly = true)
    public List<TopUpView> recent(Long userId) {
        return topups.findByUserIdOrderByCreatedAtDescIdDesc(userId, PageRequest.of(0, 20)).stream()
                .map(t -> TopUpView.of(t, null)).toList();
    }

    /** Credits the wallet if Razorpay confirms the payment. Safe to call any number of times for the same order. */
    TopUp settle(String orderId, String paymentId) {
        TopUp t = topups.findForUpdate(orderId).orElseThrow(() -> ApiException.notFound("Top-up not found"));
        // If this transaction read the row before (confirm does), the locked query hands back that earlier copy.
        // Re-read it now that the lock is held, or two requests could both see CREATED and both credit.
        em.refresh(t);
        if (t.getStatus() == TopUp.Status.PAID) return t;

        RazorpayClient.Payment p = razorpay.payment(paymentId);
        if (!orderId.equals(p.orderId()) || p.amountPaise() != t.getAmountPaise() || !t.getCurrency().equalsIgnoreCase(p.currency())) {
            t.failed(paymentId, "The payment does not match this top-up");
            audit.log("razorpay", "TOPUP_MISMATCH", "order:" + orderId, "payment=" + paymentId + " amount=" + p.amountPaise());
            return t;
        }
        if ("authorized".equals(p.status())) p = razorpay.capture(paymentId, t.getAmountPaise(), t.getCurrency());
        if ("captured".equals(p.status())) {
            BankTransaction credited = transactions.creditTopUp(t.getUserId(), t.getAccountId(), t.getAmount(), paymentId);
            if (credited == null) {
                t.failed(paymentId, "The account was closed before the payment arrived. Refund it from the Razorpay dashboard.");
                audit.log("razorpay", "TOPUP_NEEDS_REFUND", "order:" + orderId, "payment=" + paymentId);
            } else {
                t.paid(paymentId, credited.getId(), clock.instant());
            }
        } else if ("failed".equals(p.status())) {
            t.failed(paymentId, p.error() == null ? "Card payment failed" : p.error());
        }
        return t;
    }

    private static String shortHash(String s) {
        return sha256(s.getBytes(StandardCharsets.UTF_8)).substring(0, 16);
    }

    private static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
