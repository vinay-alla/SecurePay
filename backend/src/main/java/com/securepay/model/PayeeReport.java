package com.securepay.model;

import jakarta.persistence.*;

import java.time.Instant;

/** A customer reporting another user as a scammer. One report per reporter per payee. */
@Entity
@Table(name = "payee_reports")
public class PayeeReport {

    public enum Reason { SCAM, FAKE_SELLER, IMPERSONATION, HARASSMENT, OTHER }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long reporterId;

    @Column(nullable = false)
    private Long reportedUserId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Reason reason;

    private String details;

    @Column(nullable = false)
    private Instant createdAt;

    protected PayeeReport() {
    }

    public PayeeReport(Long reporterId, Long reportedUserId, Reason reason, String details, Instant createdAt) {
        this.reporterId = reporterId;
        this.reportedUserId = reportedUserId;
        this.reason = reason;
        this.details = details;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public Long getReporterId() { return reporterId; }
    public Long getReportedUserId() { return reportedUserId; }
    public Reason getReason() { return reason; }
    public String getDetails() { return details; }
    public Instant getCreatedAt() { return createdAt; }
}
