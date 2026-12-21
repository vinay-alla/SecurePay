package com.securepay.model;

import com.securepay.ledger.Money;
import com.securepay.live.LiveChangeListener;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@EntityListeners(LiveChangeListener.class)
@Table(name = "transactions")
public class BankTransaction {

    public enum Type { TRANSFER, DEPOSIT, WITHDRAWAL, BILL_PAYMENT, MERCHANT_PAYMENT, REVERSAL }

    public enum Category {
        TRANSFER, FOOD, SHOPPING, EDUCATION, TRANSPORT, ENTERTAINMENT, HEALTHCARE, UTILITIES, RENT, SALARY, OTHER
    }

    public enum Status {
        /** Money moved. */
        COMPLETED,
        /** Waiting for the customer to enter an OTP. Funds are held. */
        PENDING_VERIFICATION,
        /** Waiting for a fraud analyst. Funds are held. */
        HELD,
        /** Blocked by the risk engine or rejected by a reviewer. */
        DECLINED,
        /** Failed a mandatory check (insufficient funds, frozen account, limit). */
        FAILED,
        /** Completed, then refunded by a REVERSAL transaction. */
        REVERSED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String reference;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "initiated_by")
    private User initiatedBy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "from_account_id")
    private Account fromAccount;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "to_account_id")
    private Account toAccount;

    @Column(nullable = false)
    private long amountPaise;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Type type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Category category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    private Integer riskScore;

    @Enumerated(EnumType.STRING)
    private RiskLevel riskLevel;

    private String description;
    private String deviceId;
    private String failureReason;
    private String otpHash;
    private Instant otpExpiresAt;
    private int otpAttempts;
    private int otpResends;
    private String reviewedBy;
    private Long cardId;
    private Long scheduledPaymentId;
    private Long reversalOf;
    private String merchantReference;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant completedAt;

    protected BankTransaction() {
    }

    public BankTransaction(String reference, User initiatedBy, Account fromAccount, Account toAccount,
                           BigDecimal amount, Type type, Category category, String description,
                           String deviceId, Instant createdAt) {
        this.reference = reference;
        this.initiatedBy = initiatedBy;
        this.fromAccount = fromAccount;
        this.toAccount = toAccount;
        this.amountPaise = Money.toPaise(amount);
        this.type = type;
        this.category = category;
        this.description = description;
        this.deviceId = deviceId;
        this.createdAt = createdAt;
        this.status = Status.FAILED; // overwritten once processing finishes
    }

    public void complete(Instant now) {
        this.status = Status.COMPLETED;
        this.completedAt = now;
        clearOtp();
    }

    public void fail(String reason) {
        this.status = Status.FAILED;
        this.failureReason = reason;
    }

    public void decline(String reason) {
        this.status = Status.DECLINED;
        this.failureReason = reason;
        clearOtp();
    }

    public void clearOtp() {
        this.otpHash = null;
        this.otpExpiresAt = null;
    }

    public Long getId() { return id; }
    public String getReference() { return reference; }
    public User getInitiatedBy() { return initiatedBy; }
    public Account getFromAccount() { return fromAccount; }
    public Account getToAccount() { return toAccount; }
    public BigDecimal getAmount() { return Money.toRupees(amountPaise); }
    public long getAmountPaise() { return amountPaise; }
    public Type getType() { return type; }
    public Category getCategory() { return category; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public Integer getRiskScore() { return riskScore; }
    public void setRiskScore(Integer riskScore) { this.riskScore = riskScore; }
    public RiskLevel getRiskLevel() { return riskLevel; }
    public void setRiskLevel(RiskLevel riskLevel) { this.riskLevel = riskLevel; }
    public String getDescription() { return description; }
    public String getDeviceId() { return deviceId; }
    public String getFailureReason() { return failureReason; }
    public String getOtpHash() { return otpHash; }
    public void setOtpHash(String otpHash) { this.otpHash = otpHash; }
    public Instant getOtpExpiresAt() { return otpExpiresAt; }
    public void setOtpExpiresAt(Instant otpExpiresAt) { this.otpExpiresAt = otpExpiresAt; }
    public int getOtpResends() { return otpResends; }
    public void setOtpResends(int otpResends) { this.otpResends = otpResends; }
    public int getOtpAttempts() { return otpAttempts; }
    public void setOtpAttempts(int otpAttempts) { this.otpAttempts = otpAttempts; }
    public String getReviewedBy() { return reviewedBy; }
    public void setReviewedBy(String reviewedBy) { this.reviewedBy = reviewedBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getCompletedAt() { return completedAt; }
    public Long getCardId() { return cardId; }
    public void setCardId(Long cardId) { this.cardId = cardId; }
    public Long getScheduledPaymentId() { return scheduledPaymentId; }
    public void setScheduledPaymentId(Long scheduledPaymentId) { this.scheduledPaymentId = scheduledPaymentId; }
    public Long getReversalOf() { return reversalOf; }
    public void setReversalOf(Long reversalOf) { this.reversalOf = reversalOf; }
    public String getMerchantReference() { return merchantReference; }
    public void setMerchantReference(String merchantReference) { this.merchantReference = merchantReference; }
}
