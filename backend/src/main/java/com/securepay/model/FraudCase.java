package com.securepay.model;

import com.securepay.live.LiveChangeListener;
import jakarta.persistence.*;

import java.time.Instant;

/**
 * Investigation case. Lifecycle: OPEN -> INVESTIGATING -> RESOLVED (CONFIRMED_FRAUD or FALSE_POSITIVE) -> CLOSED.
 */
@Entity
@EntityListeners(LiveChangeListener.class)
@Table(name = "fraud_cases")
public class FraudCase {

    public enum Source { RISK_ENGINE, CUSTOMER_DISPUTE, ANALYST, PAYEE_REPORT }

    public enum Priority { LOW, MEDIUM, HIGH, CRITICAL }

    public enum Status { OPEN, INVESTIGATING, RESOLVED, CLOSED }

    public enum Resolution { CONFIRMED_FRAUD, FALSE_POSITIVE, CUSTOMER_ERROR, NO_ACTION }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String caseNumber;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "transaction_id")
    private BankTransaction transaction;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id")
    private User customer;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Source source;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Priority priority;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.OPEN;

    private Integer riskScore;

    @Column(nullable = false, length = 500)
    private String summary;

    private String assignedTo;

    @Enumerated(EnumType.STRING)
    private Resolution resolution;

    @Column(length = 1000)
    private String resolutionNote;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    private Instant resolvedAt;

    protected FraudCase() {
    }

    public FraudCase(String caseNumber, BankTransaction transaction, User customer, Source source, Priority priority,
                     Integer riskScore, String summary, Instant now) {
        this.caseNumber = caseNumber;
        this.transaction = transaction;
        this.customer = customer;
        this.source = source;
        this.priority = priority;
        this.riskScore = riskScore;
        this.summary = summary.length() <= 500 ? summary : summary.substring(0, 497) + "...";
        this.createdAt = now;
        this.updatedAt = now;
    }

    public boolean isOpen() {
        return status == Status.OPEN || status == Status.INVESTIGATING;
    }

    public void resolve(Resolution resolution, String note, String by, Instant now) {
        this.resolution = resolution;
        this.resolutionNote = note;
        this.status = Status.RESOLVED;
        this.resolvedAt = now;
        this.updatedAt = now;
        if (this.assignedTo == null) this.assignedTo = by;
    }

    public Long getId() { return id; }
    public String getCaseNumber() { return caseNumber; }
    public BankTransaction getTransaction() { return transaction; }
    public User getCustomer() { return customer; }
    public Source getSource() { return source; }
    public Priority getPriority() { return priority; }
    public void setPriority(Priority priority) { this.priority = priority; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public Integer getRiskScore() { return riskScore; }
    public String getSummary() { return summary; }
    public String getAssignedTo() { return assignedTo; }
    public void setAssignedTo(String assignedTo) { this.assignedTo = assignedTo; }
    public Resolution getResolution() { return resolution; }
    public String getResolutionNote() { return resolutionNote; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Instant getResolvedAt() { return resolvedAt; }
}
