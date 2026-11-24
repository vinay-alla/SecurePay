package com.securepay.model;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

/** A simulated virtual debit card linked to one account. Only the last four digits are kept. */
@Entity
@Table(name = "cards")
public class Card {

    public enum Status { ACTIVE, FROZEN, CANCELLED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id")
    private Account account;

    @Column(nullable = false)
    private String last4;

    @Column(nullable = false)
    private String network;

    @Column(nullable = false)
    private String holderName;

    private int expiryMonth;
    private int expiryYear;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.ACTIVE;

    private boolean onlineEnabled = true;
    private boolean internationalEnabled;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal perTxnLimit;

    @Column(nullable = false)
    private Instant createdAt;

    protected Card() {
    }

    public Card(User user, Account account, String last4, String network, String holderName,
                int expiryMonth, int expiryYear, BigDecimal perTxnLimit, Instant createdAt) {
        this.user = user;
        this.account = account;
        this.last4 = last4;
        this.network = network;
        this.holderName = holderName;
        this.expiryMonth = expiryMonth;
        this.expiryYear = expiryYear;
        this.perTxnLimit = perTxnLimit;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public User getUser() { return user; }
    public Account getAccount() { return account; }
    public String getLast4() { return last4; }
    public String getNetwork() { return network; }
    public String getHolderName() { return holderName; }
    public int getExpiryMonth() { return expiryMonth; }
    public int getExpiryYear() { return expiryYear; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public boolean isOnlineEnabled() { return onlineEnabled; }
    public void setOnlineEnabled(boolean onlineEnabled) { this.onlineEnabled = onlineEnabled; }
    public boolean isInternationalEnabled() { return internationalEnabled; }
    public void setInternationalEnabled(boolean internationalEnabled) { this.internationalEnabled = internationalEnabled; }
    public BigDecimal getPerTxnLimit() { return perTxnLimit; }
    public void setPerTxnLimit(BigDecimal perTxnLimit) { this.perTxnLimit = perTxnLimit; }
    public Instant getCreatedAt() { return createdAt; }
}
