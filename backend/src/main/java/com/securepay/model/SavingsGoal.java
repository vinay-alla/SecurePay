package com.securepay.model;

import com.securepay.ledger.Money;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/** A savings target the customer tracks progress against. */
@Entity
@Table(name = "savings_goals")
public class SavingsGoal {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private long targetAmountPaise;

    @Column(nullable = false)
    private long savedAmountPaise;

    private LocalDate targetDate;

    @Column(nullable = false)
    private Instant createdAt;

    protected SavingsGoal() {
    }

    public SavingsGoal(User user, String name, BigDecimal targetAmount, LocalDate targetDate, Instant createdAt) {
        this.user = user;
        this.name = name;
        this.targetAmountPaise = Money.toPaise(targetAmount);
        this.targetDate = targetDate;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public User getUser() { return user; }
    public String getName() { return name; }
    public BigDecimal getTargetAmount() { return Money.toRupees(targetAmountPaise); }
    public BigDecimal getSavedAmount() { return Money.toRupees(savedAmountPaise); }
    public void setSavedAmount(BigDecimal savedAmount) { this.savedAmountPaise = Money.toPaise(savedAmount); }
    public LocalDate getTargetDate() { return targetDate; }
    public Instant getCreatedAt() { return createdAt; }
}
