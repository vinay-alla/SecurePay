package com.securepay.model;

import com.securepay.live.LiveChangeListener;
import jakarta.persistence.*;

import java.time.Instant;

/**
 * One signed-in browser. Its refresh token is "selector.secret": the selector finds the row, and only a hash of the
 * secret is stored. The secret is replaced on every use; see SessionService.
 */
@Entity
@EntityListeners(LiveChangeListener.class)
@Table(name = "user_sessions")
public class UserSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false, unique = true)
    private String selector;

    @Column(nullable = false)
    private String tokenHash;
    private String previousHash;

    @Column(nullable = false)
    private Instant rotatedAt;

    private String deviceId;
    private String userAgent;
    private String ipAddress;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant lastUsedAt;

    @Column(nullable = false)
    private Instant expiresAt;

    private Instant revokedAt;
    private String revokedReason;

    protected UserSession() {
    }

    public UserSession(Long userId, String selector, String tokenHash, String deviceId, String userAgent,
                       String ipAddress, Instant now, Instant expiresAt) {
        this.userId = userId;
        this.selector = selector;
        this.tokenHash = tokenHash;
        this.deviceId = deviceId;
        this.userAgent = userAgent;
        this.ipAddress = ipAddress;
        this.createdAt = now;
        this.rotatedAt = now;
        this.lastUsedAt = now;
        this.expiresAt = expiresAt;
    }

    public void rotate(String newHash, String ip, Instant now, Instant newExpiry) {
        this.previousHash = tokenHash;
        this.tokenHash = newHash;
        this.rotatedAt = now;
        this.lastUsedAt = now;
        this.ipAddress = ip;
        this.expiresAt = newExpiry;
    }

    public void revoke(String reason, Instant now) {
        if (revokedAt != null) return;
        this.revokedAt = now;
        this.revokedReason = reason;
    }

    public boolean isActive(Instant now) {
        return revokedAt == null && expiresAt.isAfter(now);
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public String getTokenHash() { return tokenHash; }
    public String getPreviousHash() { return previousHash; }
    public Instant getRotatedAt() { return rotatedAt; }
    public String getDeviceId() { return deviceId; }
    public String getUserAgent() { return userAgent; }
    public String getIpAddress() { return ipAddress; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLastUsedAt() { return lastUsedAt; }
    public Instant getRevokedAt() { return revokedAt; }
}
