package com.securepay.model;

import com.securepay.ledger.Money;
import com.securepay.live.LiveChangeListener;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@EntityListeners(LiveChangeListener.class)
@Table(name = "accounts")
public class Account {

    public static final String HOME_COUNTRY = "IN";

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
    @Column(nullable = false)
    private long balancePaise;

    /** Money reserved for transactions waiting for OTP verification or admin review. */
    @Column(nullable = false)
    private long heldBalancePaise;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.ACTIVE;

    @Column(nullable = false)
    private boolean systemAccount;

    /** Customer-chosen limits. Null means "use the bank-wide limit". They can only be lower than the bank's. */
    private Long perTxnLimitPaise;
    private Long dailyLimitPaise;
    private Long monthlyLimitPaise;

    /** Set for verified merchant and biller accounts (e.g. UTILITIES, FOOD). */
    private String merchantCategory;

    /** Country the merchant is based in (ISO code, "IN" for India). Null for ordinary accounts. */
    @Column(length = 2)
    private String merchantCountry;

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
        return Money.toRupees(Math.subtractExact(balancePaise, heldBalancePaise));
    }

    public boolean isOwnedBy(Long userId) {
        return user != null && user.getId().equals(userId);
    }

    /**
     * The only way a balance changes: by applying a new ledger entry, which then records the balance it led to.
     * There is deliberately no setBalance.
     */
    void apply(LedgerEntry entry) {
        long signed = entry.getDirection() == LedgerEntry.Direction.CREDIT ? entry.getAmountPaise() : -entry.getAmountPaise();
        balancePaise = Math.addExact(balancePaise, signed);
        // The system cash account represents the bank's own money and may go negative; customers may not.
        if (balancePaise < 0 && !systemAccount) {
            throw new IllegalStateException("Posting would overdraw account " + accountNumber);
        }
    }

    public long getBalancePaise() { return balancePaise; }

    public void hold(BigDecimal amount) {
        heldBalancePaise = Math.addExact(heldBalancePaise, Money.toPaise(amount));
    }

    public void releaseHold(BigDecimal amount) {
        heldBalancePaise = Math.subtractExact(heldBalancePaise, Money.toPaise(amount));
        if (heldBalancePaise < 0) {
            throw new IllegalStateException("Held balance cannot go negative on " + accountNumber);
        }
    }

    public Long getId() { return id; }
    public String getAccountNumber() { return accountNumber; }
    public User getUser() { return user; }
    public Type getType() { return type; }
    public BigDecimal getBalance() { return Money.toRupees(balancePaise); }
    public BigDecimal getHeldBalance() { return Money.toRupees(heldBalancePaise); }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public boolean isSystemAccount() { return systemAccount; }
    public Instant getCreatedAt() { return createdAt; }
    public BigDecimal getPerTxnLimit() { return Money.toRupeesOrNull(perTxnLimitPaise); }
    public void setPerTxnLimit(BigDecimal perTxnLimit) { this.perTxnLimitPaise = Money.toPaiseOrNull(perTxnLimit); }
    public BigDecimal getDailyLimit() { return Money.toRupeesOrNull(dailyLimitPaise); }
    public void setDailyLimit(BigDecimal dailyLimit) { this.dailyLimitPaise = Money.toPaiseOrNull(dailyLimit); }
    public BigDecimal getMonthlyLimit() { return Money.toRupeesOrNull(monthlyLimitPaise); }
    public void setMonthlyLimit(BigDecimal monthlyLimit) { this.monthlyLimitPaise = Money.toPaiseOrNull(monthlyLimit); }
    public String getMerchantCategory() { return merchantCategory; }
    public String getMerchantCountry() { return merchantCountry; }
    public void makeMerchant(String category, String country) {
        this.merchantCategory = category;
        this.merchantCountry = country;
    }
    public boolean isForeignMerchant() { return merchantCategory != null && !HOME_COUNTRY.equals(merchantCountry); }
    public boolean isMerchant() { return merchantCategory != null; }
}
