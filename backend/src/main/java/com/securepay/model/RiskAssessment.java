package com.securepay.model;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "risk_assessments")
public class RiskAssessment {

    public enum Decision { APPROVE, VERIFY, HOLD, DECLINE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transaction_id")
    private BankTransaction transaction;

    private int ruleScore;
    private Double mlProbability;
    private String modelVersion;
    private int finalScore;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RiskLevel riskLevel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Decision decision;

    /** Human-readable reasons, one per line, e.g. "+25 Unusually large amount: ...". */
    @Column(length = 4000)
    private String reasons;

    /** What the model was asked (JSON, names as in ml-service/training/features.py). Null for payments before V16. */
    @Column(length = 1000)
    private String features;

    @Column(nullable = false)
    private Instant createdAt;

    protected RiskAssessment() {
    }

    public RiskAssessment(BankTransaction transaction, int ruleScore, Double mlProbability, String modelVersion,
                          int finalScore, RiskLevel riskLevel, Decision decision, String reasons, String features,
                          Instant createdAt) {
        this.transaction = transaction;
        this.ruleScore = ruleScore;
        this.mlProbability = mlProbability;
        this.modelVersion = modelVersion;
        this.finalScore = finalScore;
        this.riskLevel = riskLevel;
        this.decision = decision;
        this.reasons = reasons;
        this.features = features;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public BankTransaction getTransaction() { return transaction; }
    public int getRuleScore() { return ruleScore; }
    public Double getMlProbability() { return mlProbability; }
    public String getModelVersion() { return modelVersion; }
    public int getFinalScore() { return finalScore; }
    public RiskLevel getRiskLevel() { return riskLevel; }
    public Decision getDecision() { return decision; }
    public String getReasons() { return reasons; }
    public String getFeatures() { return features; }
    public Instant getCreatedAt() { return createdAt; }
}
