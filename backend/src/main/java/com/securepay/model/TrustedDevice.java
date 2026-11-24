package com.securepay.model;

import jakarta.persistence.*;

import java.time.Instant;

/** A browser/device a user has signed in from. Only devices with trusted=true avoid the NEW_DEVICE risk signal. */
@Entity
@Table(name = "trusted_devices")
public class TrustedDevice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false)
    private String deviceId;

    private String label;
    private boolean trusted;

    @Column(nullable = false)
    private Instant firstSeenAt;

    @Column(nullable = false)
    private Instant lastSeenAt;

    protected TrustedDevice() {
    }

    public TrustedDevice(Long userId, String deviceId, String label, boolean trusted, Instant now) {
        this.userId = userId;
        this.deviceId = deviceId;
        this.label = label;
        this.trusted = trusted;
        this.firstSeenAt = now;
        this.lastSeenAt = now;
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public String getDeviceId() { return deviceId; }
    public String getLabel() { return label; }
    public boolean isTrusted() { return trusted; }
    public void setTrusted(boolean trusted) { this.trusted = trusted; }
    public Instant getFirstSeenAt() { return firstSeenAt; }
    public Instant getLastSeenAt() { return lastSeenAt; }
    public void setLastSeenAt(Instant lastSeenAt) { this.lastSeenAt = lastSeenAt; }
}
