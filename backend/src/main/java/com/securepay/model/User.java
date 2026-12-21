package com.securepay.model;

import org.hibernate.annotations.DynamicUpdate;
import com.securepay.security.FieldCipher;
import com.securepay.security.EncryptedText;
import com.securepay.live.LiveChangeListener;
import jakarta.persistence.*;

import java.time.Instant;

@Entity
@DynamicUpdate // only changed columns, so saving a profile never overwrites a failure counter another request just raised
@EntityListeners(LiveChangeListener.class)
@Table(name = "users")
public class User {

    public enum Role { CUSTOMER, ADMIN }

    public enum Status { ACTIVE, DISABLED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String fullName;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.ACTIVE;

    private int failedLoginAttempts;
    private Instant lockedUntil;
    private Instant passwordChangedAt;

    /** Bumped on logout-everywhere and password change/reset; tokens carrying an older value are rejected. */
    private int tokenVersion;
    private boolean twoFactorEnabled;
    private boolean emailVerified;
    /** Encrypted in the database; phoneHash is its keyed hash for look-ups and uniqueness. */
    @Convert(converter = EncryptedText.class)
    private String phone;
    private String phoneHash;

    @Column(nullable = false)
    private String preferredLanguage = "en";

    /** UPI-style handle people can pay, e.g. "asha@securepay". */
    private String payId;
    /** BCrypt hash of the 4-6 digit payment PIN that authorises every outgoing payment. */
    private String pinHash;
    private int pinFailedAttempts;
    private Instant pinLockedUntil;
    /** Account that receives money sent to the Pay ID or phone number. */
    private Long primaryAccountId;
    /** Authenticator-app (TOTP) secret, AES-GCM encrypted; see TotpService. */
    private String totpSecret;
    private boolean totpEnabled;
    /** Last 30-second step a TOTP code was accepted for; older or equal steps are refused (no replay). */
    private Long totpLastStep;
    /** Comma-separated SHA-256 hashes of unused recovery codes. */
    private String totpRecoveryCodes;

    @Column(nullable = false)
    private Instant createdAt;

    protected User() {
    }

    public User(String fullName, String email, String passwordHash, Role role, Instant createdAt) {
        this.fullName = fullName;
        this.email = email;
        this.passwordHash = passwordHash;
        this.role = role;
        this.createdAt = createdAt;
    }

    public boolean isLocked(Instant now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }

    public Long getId() { return id; }
    public String getFullName() { return fullName; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public Role getRole() { return role; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public int getFailedLoginAttempts() { return failedLoginAttempts; }
    public void setFailedLoginAttempts(int failedLoginAttempts) { this.failedLoginAttempts = failedLoginAttempts; }
    public Instant getLockedUntil() { return lockedUntil; }
    public void setLockedUntil(Instant lockedUntil) { this.lockedUntil = lockedUntil; }
    public Instant getPasswordChangedAt() { return passwordChangedAt; }
    public void setPasswordChangedAt(Instant passwordChangedAt) { this.passwordChangedAt = passwordChangedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public void setFullName(String fullName) { this.fullName = fullName; }
    public int getTokenVersion() { return tokenVersion; }
    public void revokeTokens() { this.tokenVersion++; }
    public String getTotpSecret() { return totpSecret; }
    public void setTotpSecret(String totpSecret) { this.totpSecret = totpSecret; }
    public boolean isTotpEnabled() { return totpEnabled; }
    public void setTotpEnabled(boolean totpEnabled) { this.totpEnabled = totpEnabled; }
    public Long getTotpLastStep() { return totpLastStep; }
    public void setTotpLastStep(Long totpLastStep) { this.totpLastStep = totpLastStep; }
    public String getTotpRecoveryCodes() { return totpRecoveryCodes; }
    public void setTotpRecoveryCodes(String totpRecoveryCodes) { this.totpRecoveryCodes = totpRecoveryCodes; }
    public boolean isTwoFactorEnabled() { return twoFactorEnabled; }
    public void setTwoFactorEnabled(boolean twoFactorEnabled) { this.twoFactorEnabled = twoFactorEnabled; }
    public boolean isEmailVerified() { return emailVerified; }
    public void setEmailVerified(boolean emailVerified) { this.emailVerified = emailVerified; }
    public String getPhone() { return phone; }
    public void setPhone(String phone, FieldCipher cipher) {
        this.phone = phone;
        this.phoneHash = cipher.lookupHash(phone);
    }
    public String getPreferredLanguage() { return preferredLanguage; }
    public void setPreferredLanguage(String preferredLanguage) { this.preferredLanguage = preferredLanguage; }
    public String getPayId() { return payId; }
    public void setPayId(String payId) { this.payId = payId; }
    public String getPinHash() { return pinHash; }
    public void setPinHash(String pinHash) { this.pinHash = pinHash; }
    public boolean hasPin() { return pinHash != null; }
    public int getPinFailedAttempts() { return pinFailedAttempts; }
    public void setPinFailedAttempts(int pinFailedAttempts) { this.pinFailedAttempts = pinFailedAttempts; }
    public Instant getPinLockedUntil() { return pinLockedUntil; }
    public void setPinLockedUntil(Instant pinLockedUntil) { this.pinLockedUntil = pinLockedUntil; }
    public Long getPrimaryAccountId() { return primaryAccountId; }
    public void setPrimaryAccountId(Long primaryAccountId) { this.primaryAccountId = primaryAccountId; }
}
