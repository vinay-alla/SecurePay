package com.securepay.model;

import com.securepay.ledger.Money;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

/** Money added by card through Razorpay (test mode). Becomes PAID once, when the wallet is credited. */
@Entity
@Table(name = "topups")
public class TopUp {

    public enum Status { CREATED, PAID, FAILED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false)
    private Long accountId;

    @Column(nullable = false)
    private long amountPaise;

    @Column(nullable = false)
    private String currency;

    @Column(nullable = false)
    private String idempotencyKey;

    @Column(name = "razorpay_order_id", nullable = false, unique = true)
    private String orderId;

    @Column(name = "razorpay_payment_id", unique = true)
    private String paymentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    private Long transactionId;
    private String failureReason;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant paidAt;

    protected TopUp() {
    }

    public TopUp(Long userId, Long accountId, long amountPaise, String currency, String idempotencyKey, String orderId,
                 Instant now) {
        this.userId = userId;
        this.accountId = accountId;
        this.amountPaise = amountPaise;
        this.currency = currency;
        this.idempotencyKey = idempotencyKey;
        this.orderId = orderId;
        this.status = Status.CREATED;
        this.createdAt = now;
    }

    public void paid(String paymentId, Long transactionId, Instant now) {
        this.paymentId = paymentId;
        this.transactionId = transactionId;
        this.status = Status.PAID;
        this.paidAt = now;
    }

    /** A failed card attempt. The customer may still pay the same order with another card, so FAILED can become PAID. */
    public void failed(String paymentId, String reason) {
        if (status == Status.PAID) return;
        if (paymentId != null) this.paymentId = paymentId;
        this.status = Status.FAILED;
        this.failureReason = reason == null || reason.length() <= 255 ? reason : reason.substring(0, 255);
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public Long getAccountId() { return accountId; }
    public long getAmountPaise() { return amountPaise; }
    public BigDecimal getAmount() { return Money.toRupees(amountPaise); }
    public String getCurrency() { return currency; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getOrderId() { return orderId; }
    public String getPaymentId() { return paymentId; }
    public Status getStatus() { return status; }
    public Long getTransactionId() { return transactionId; }
    public String getFailureReason() { return failureReason; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getPaidAt() { return paidAt; }
}
