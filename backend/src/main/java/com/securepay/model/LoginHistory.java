package com.securepay.model;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "login_history")
public class LoginHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    private boolean success;
    private String ipAddress;
    private String userAgent;
    private String deviceId;

    @Column(nullable = false)
    private Instant createdAt;

    protected LoginHistory() {
    }

    public LoginHistory(Long userId, boolean success, String ipAddress, String userAgent, String deviceId, Instant createdAt) {
        this.userId = userId;
        this.success = success;
        this.ipAddress = ipAddress;
        this.userAgent = userAgent;
        this.deviceId = deviceId;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public boolean isSuccess() { return success; }
    public String getIpAddress() { return ipAddress; }
    public String getUserAgent() { return userAgent; }
    public String getDeviceId() { return deviceId; }
    public Instant getCreatedAt() { return createdAt; }
}
