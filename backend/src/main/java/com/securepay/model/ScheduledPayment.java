package com.securepay.model;

import com.securepay.ledger.Money;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/** A one-off future transfer or a recurring one. Each run goes through the normal risk pipeline. */
@Entity
@Table(name = "scheduled_payments")
public class ScheduledPayment {

    public enum Frequency { ONCE, DAILY, WEEKLY, MONTHLY }

    public enum Status { ACTIVE, PAUSED, COMPLETED, CANCELLED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "from_account_id")
    private Account fromAccount;

    @Column(nullable = false)
    private String toAccountNumber;

    @Column(nullable = false)
    private long amountPaise;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private BankTransaction.Category category;

    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Frequency frequency;

    @Column(nullable = false)
    private Instant nextRunAt;

    /** The day a monthly payment was set up for (1-31). Months without it use their last day; see ScheduleService. */
    @Column(nullable = false)
    private int dayOfMonth;

    private LocalDate endDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.ACTIVE;

    private String deviceId;
    private int runs;
    private String lastStatus;
    private String lastMessage;
    private Instant lastRunAt;

    @Column(nullable = false)
    private Instant createdAt;

    protected ScheduledPayment() {
    }

    public ScheduledPayment(User user, Account fromAccount, String toAccountNumber, BigDecimal amount,
                            BankTransaction.Category category, String description, Frequency frequency,
                            Instant nextRunAt, int dayOfMonth, LocalDate endDate, String deviceId, Instant createdAt) {
        this.user = user;
        this.fromAccount = fromAccount;
        this.toAccountNumber = toAccountNumber;
        this.amountPaise = Money.toPaise(amount);
        this.category = category;
        this.description = description;
        this.frequency = frequency;
        this.nextRunAt = nextRunAt;
        this.dayOfMonth = dayOfMonth;
        this.endDate = endDate;
        this.deviceId = deviceId;
        this.createdAt = createdAt;
    }

    public void recordRun(String status, String message, Instant at) {
        this.runs++;
        this.lastStatus = status;
        this.lastMessage = message == null || message.length() <= 255 ? message : message.substring(0, 255);
        this.lastRunAt = at;
    }

    public Long getId() { return id; }
    public User getUser() { return user; }
    public Account getFromAccount() { return fromAccount; }
    public String getToAccountNumber() { return toAccountNumber; }
    public BigDecimal getAmount() { return Money.toRupees(amountPaise); }
    public BankTransaction.Category getCategory() { return category; }
    public String getDescription() { return description; }
    public Frequency getFrequency() { return frequency; }
    public Instant getNextRunAt() { return nextRunAt; }
    public void setNextRunAt(Instant nextRunAt) { this.nextRunAt = nextRunAt; }
    public int getDayOfMonth() { return dayOfMonth; }
    public LocalDate getEndDate() { return endDate; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public String getDeviceId() { return deviceId; }
    public int getRuns() { return runs; }
    public String getLastStatus() { return lastStatus; }
    public String getLastMessage() { return lastMessage; }
    public Instant getLastRunAt() { return lastRunAt; }
    public Instant getCreatedAt() { return createdAt; }
}
