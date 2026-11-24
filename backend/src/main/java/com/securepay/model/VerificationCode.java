package com.securepay.model;

import jakarta.persistence.*;

import java.time.Instant;

/**
 * A one-time code sent (in this simulation: shown in demo mode) to the user.
 * The client refers to it by an unguessable random "challenge"; only a hash of the code is stored.
 */
@Entity
@Table(name = "verification_codes")
public class VerificationCode {

    public enum Purpose { LOGIN_2FA, PASSWORD_RESET, EMAIL_VERIFY }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Purpose purpose;

    @Column(nullable = false, unique = true)
    private String challenge;

    @Column(nullable = false)
    private String codeHash;

    @Column(nullable = false)
    private Instant expiresAt;

    private int attempts;
    private boolean used;

    @Column(nullable = false)
    private Instant createdAt;

    protected VerificationCode() {
    }

    public VerificationCode(User user, Purpose purpose, String challenge, String codeHash, Instant expiresAt, Instant now) {
        this.user = user;
        this.purpose = purpose;
        this.challenge = challenge;
        this.codeHash = codeHash;
        this.expiresAt = expiresAt;
        this.createdAt = now;
    }

    public Long getId() { return id; }
    public User getUser() { return user; }
    public Purpose getPurpose() { return purpose; }
    public String getChallenge() { return challenge; }
    public String getCodeHash() { return codeHash; }
    public Instant getExpiresAt() { return expiresAt; }
    public int getAttempts() { return attempts; }
    public void setAttempts(int attempts) { this.attempts = attempts; }
    public boolean isUsed() { return used; }
    public void setUsed(boolean used) { this.used = used; }
    public Instant getCreatedAt() { return createdAt; }
}
