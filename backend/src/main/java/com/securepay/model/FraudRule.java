package com.securepay.model;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "fraud_rules")
public class FraudRule {

    public enum Kind { SCORING, LIMIT, THRESHOLD }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Kind kind;

    @Column(nullable = false)
    private String name;

    private String description;
    private int points;

    @Column(precision = 19, scale = 2)
    private BigDecimal threshold;

    private boolean enabled;

    @Column(nullable = false)
    private Instant updatedAt;

    protected FraudRule() {
    }

    public Long getId() { return id; }
    public String getCode() { return code; }
    public Kind getKind() { return kind; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public int getPoints() { return points; }
    public void setPoints(int points) { this.points = points; }
    public BigDecimal getThreshold() { return threshold; }
    public void setThreshold(BigDecimal threshold) { this.threshold = threshold; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
