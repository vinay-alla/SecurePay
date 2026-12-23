package com.securepay.model;

import jakarta.persistence.*;

import java.time.Instant;

/** The public half of a customer's passkey. Ids, handle and key are base64url text. */
@Entity
@Table(name = "passkeys")
public class Passkey {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false)
    private String userHandle;

    @Column(nullable = false, unique = true)
    private String credentialId;

    @Column(nullable = false)
    private String publicKey;

    private long signatureCount;

    @Column(nullable = false)
    private String label;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant lastUsedAt;

    protected Passkey() {
    }

    public Passkey(Long userId, String userHandle, String credentialId, String publicKey, long signatureCount, String label,
                   Instant now) {
        this.userId = userId;
        this.userHandle = userHandle;
        this.credentialId = credentialId;
        this.publicKey = publicKey;
        this.signatureCount = signatureCount;
        this.label = label;
        this.createdAt = now;
    }

    public void used(long newSignatureCount, Instant now) {
        this.signatureCount = newSignatureCount;
        this.lastUsedAt = now;
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public String getUserHandle() { return userHandle; }
    public String getCredentialId() { return credentialId; }
    public String getPublicKey() { return publicKey; }
    public long getSignatureCount() { return signatureCount; }
    public String getLabel() { return label; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLastUsedAt() { return lastUsedAt; }
}
