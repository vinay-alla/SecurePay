package com.securepay.model;

import com.securepay.live.LiveChangeListener;
import jakarta.persistence.*;

import java.time.Instant;

@Entity
@EntityListeners(LiveChangeListener.class)
@Table(name = "support_tickets")
public class SupportTicket {

    public enum Category { GENERAL, UNAUTHORIZED_TRANSACTION, DISPUTE, FREEZE_REQUEST, CARD, ACCOUNT }

    public enum Status { OPEN, IN_PROGRESS, RESOLVED, CLOSED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String ticketNumber;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Category category;

    @Column(nullable = false)
    private String subject;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.OPEN;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "transaction_id")
    private BankTransaction transaction;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "fraud_case_id")
    private FraudCase fraudCase;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    protected SupportTicket() {
    }

    public SupportTicket(String ticketNumber, User user, Category category, String subject,
                         BankTransaction transaction, Instant now) {
        this.ticketNumber = ticketNumber;
        this.user = user;
        this.category = category;
        this.subject = subject;
        this.transaction = transaction;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public Long getId() { return id; }
    public String getTicketNumber() { return ticketNumber; }
    public User getUser() { return user; }
    public Category getCategory() { return category; }
    public String getSubject() { return subject; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public BankTransaction getTransaction() { return transaction; }
    public FraudCase getFraudCase() { return fraudCase; }
    public void setFraudCase(FraudCase fraudCase) { this.fraudCase = fraudCase; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
