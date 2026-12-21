package com.securepay.model;

import com.securepay.ledger.Money;
import com.securepay.live.LiveChangeListener;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

/** A "collect" request: requester asks payer for money. Only the payer can pay it, with their PIN. */
@Entity
@EntityListeners(LiveChangeListener.class)
@Table(name = "payment_requests")
public class PaymentRequest {

    public enum Status { PENDING, PAID, DECLINED, CANCELLED, EXPIRED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "requester_id")
    private User requester;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payer_id")
    private User payer;

    @Column(nullable = false)
    private long amountPaise;

    private String note;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.PENDING;

    private Long transactionId;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant expiresAt;

    private Instant respondedAt;

    protected PaymentRequest() {
    }

    public PaymentRequest(User requester, User payer, BigDecimal amount, String note, Instant now, Instant expiresAt) {
        this.requester = requester;
        this.payer = payer;
        this.amountPaise = Money.toPaise(amount);
        this.note = note;
        this.createdAt = now;
        this.expiresAt = expiresAt;
    }

    public void close(Status status, Instant now) {
        this.status = status;
        this.respondedAt = now;
    }

    /** Undoes a payment that did not go through in the end. */
    public void reopen(Instant now) {
        this.status = expiresAt.isAfter(now) ? Status.PENDING : Status.EXPIRED;
        this.respondedAt = status == Status.PENDING ? null : now;
        this.transactionId = null;
    }

    public Long getId() { return id; }
    public User getRequester() { return requester; }
    public User getPayer() { return payer; }
    public BigDecimal getAmount() { return Money.toRupees(amountPaise); }
    public String getNote() { return note; }
    public Status getStatus() { return status; }
    public Long getTransactionId() { return transactionId; }
    public void setTransactionId(Long transactionId) { this.transactionId = transactionId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getRespondedAt() { return respondedAt; }
}
