package com.securepay.model;

import com.securepay.live.LiveChangeListener;
import jakarta.persistence.*;

import java.time.Instant;

@Entity
@EntityListeners(LiveChangeListener.class)
@Table(name = "alerts")
public class Alert {

    public enum Severity { INFO, WARNING, CRITICAL }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    @Column(nullable = false)
    private String type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Severity severity;

    @Column(nullable = false, length = 500)
    private String message;

    @Column(name = "is_read", nullable = false)
    private boolean read;

    private Long transactionId;

    /** Where the alert was really delivered: "IN_APP", or "IN_APP,EMAIL" once the email has been sent. */
    @Column(nullable = false)
    private String channels = "IN_APP";

    @Column(nullable = false)
    private Instant createdAt;

    protected Alert() {
    }

    public Alert(User user, String type, Severity severity, String message, Long transactionId, Instant createdAt) {
        this.user = user;
        this.type = type;
        this.severity = severity;
        this.message = message;
        this.transactionId = transactionId;
        this.createdAt = createdAt;
    }

    public String getChannels() { return channels; }

    public Long getId() { return id; }
    public User getUser() { return user; }
    public String getType() { return type; }
    public Severity getSeverity() { return severity; }
    public String getMessage() { return message; }
    public boolean isRead() { return read; }
    public void setRead(boolean read) { this.read = read; }
    public Long getTransactionId() { return transactionId; }
    public Instant getCreatedAt() { return createdAt; }
}
