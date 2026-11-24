package com.securepay.model;

import jakarta.persistence.*;

import java.time.Instant;

/** Remembers which transaction a client's Idempotency-Key produced, so a retried request is not executed twice. */
@Entity
@Table(name = "idempotency_keys")
public class IdempotencyRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "idem_key", nullable = false)
    private String key;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false)
    private Long transactionId;

    @Column(nullable = false)
    private Instant createdAt;

    protected IdempotencyRecord() {
    }

    public IdempotencyRecord(String key, Long userId, Long transactionId, Instant createdAt) {
        this.key = key;
        this.userId = userId;
        this.transactionId = transactionId;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public String getKey() { return key; }
    public Long getUserId() { return userId; }
    public Long getTransactionId() { return transactionId; }
    public Instant getCreatedAt() { return createdAt; }
}
