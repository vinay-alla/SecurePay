package com.securepay.model;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "blocked_contacts")
public class BlockedContact {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false)
    private Long blockedUserId;

    @Column(nullable = false)
    private Instant createdAt;

    protected BlockedContact() {
    }

    public BlockedContact(Long userId, Long blockedUserId, Instant createdAt) {
        this.userId = userId;
        this.blockedUserId = blockedUserId;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public Long getBlockedUserId() { return blockedUserId; }
    public Instant getCreatedAt() { return createdAt; }
}
