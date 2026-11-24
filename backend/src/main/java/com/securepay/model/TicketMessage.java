package com.securepay.model;

import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;

import java.time.Instant;

@Entity
@Immutable
@Table(name = "ticket_messages")
public class TicketMessage {

    public enum AuthorType { CUSTOMER, AGENT, SYSTEM }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ticket_id")
    private SupportTicket ticket;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AuthorType authorType;

    @Column(nullable = false)
    private String authorName;

    @Column(nullable = false, length = 4000)
    private String body;

    @Column(nullable = false)
    private Instant createdAt;

    protected TicketMessage() {
    }

    public TicketMessage(SupportTicket ticket, AuthorType authorType, String authorName, String body, Instant createdAt) {
        this.ticket = ticket;
        this.authorType = authorType;
        this.authorName = authorName;
        this.body = body;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public SupportTicket getTicket() { return ticket; }
    public AuthorType getAuthorType() { return authorType; }
    public String getAuthorName() { return authorName; }
    public String getBody() { return body; }
    public Instant getCreatedAt() { return createdAt; }
}
