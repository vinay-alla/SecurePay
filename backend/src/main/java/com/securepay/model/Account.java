package com.securepay.model;

import com.securepay.live.LiveChangeListener;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@EntityListeners(LiveChangeListener.class)
@Table(name = "accounts")
public class Account {

    public enum Type { SAVINGS, CURRENT, SYSTEM }

    public enum Status { ACTIVE, FROZEN, CLOSED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String accountNumber;

    /** Null only for the internal system cash account. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false)
    private Type type;

    /** Ledger balance: money actually in the account. */
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal balance = BigDecimal.ZERO;

    /** Money reserved for transactions waiting for OTP verification or admin review. */
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal heldBalance = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.ACTIVE;

    @Column(nullable = false)
    private boolean systemAccount;

    /** Customer-chosen limits. Null means "use the bank-wide limit". They can only be lower than the bank's. */
    @Column(precision = 19, scale = 2)
    private BigDecimal perTxnLimit;
    @Column(precision = 19, scale = 2)
    private BigDecimal dailyLimit;
    @Column(precision = 19, scale = 2)
    private BigDecimal monthlyLimit;

    /** Set for verified merchant and biller accounts (e.g. UTILITIES, FOOD). */
    private String merchantCategory;

    @Version
    private long version;

    @Column(nullable = false)
    private Instant createdAt;

    protected Account() {
    }

    public Account(String accountNumber, User user, Type type, boolean systemAccount, Instant createdAt) {
        this.accountNumber = accountNumber;
        this.user = user;
        this.type = type;
        this.systemAccount = systemAccount;
        this.createdAt = createdAt;
    }

    /** What the customer can spend right now. */
    public BigDecimal getAvailableBalance() {
        return balance.subtract(heldBalance);
    }

    public boolean isOwnedBy(Long userId) {
        return user != null && user.getId().equals(userId);
    }

    public void hold(BigDecimal amount) {
        heldBalance = heldBalance.add(amount);
    }

    public void releaseHold(BigDecimal amount) {
        heldBalance = heldBalance.subtract(amount);
        if (heldBalance.signum() < 0) {
            throw new IllegalStateException("Held balance cannot go negative on " + accountNumber);
        }
    }

    public Long getId() { return id; }
    public String getAccountNumber() { return accountNumber; }
    public User getUser() { return user; }
    public Type getType() { return type; }
    public BigDecimal getBalance() { return balance; }
    public void setBalance(BigDecimal balance) { this.balance = balance; }
    public BigDecimal getHeldBalance() { return heldBalance; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public boolean isSystemAccount() { return systemAccount; }
    public Instant getCreatedAt() { return createdAt; }
    public BigDecimal getPerTxnLimit() { return perTxnLimit; }
    public void setPerTxnLimit(BigDecimal perTxnLimit) { this.perTxnLimit = perTxnLimit; }
    public BigDecimal getDailyLimit() { return dailyLimit; }
    public void setDailyLimit(BigDecimal dailyLimit) { this.dailyLimit = dailyLimit; }
    public BigDecimal getMonthlyLimit() { return monthlyLimit; }
    public void setMonthlyLimit(BigDecimal monthlyLimit) { this.monthlyLimit = monthlyLimit; }
    public String getMerchantCategory() { return merchantCategory; }
    public void setMerchantCategory(String merchantCategory) { this.merchantCategory = merchantCategory; }
    public boolean isMerchant() { return merchantCategory != null; }
}
