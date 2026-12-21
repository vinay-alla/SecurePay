package com.securepay.model;

import com.securepay.ledger.Money;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "budgets")
public class Budget {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private BankTransaction.Category category;

    @Column(nullable = false)
    private long monthlyLimitPaise;

    @Column(nullable = false)
    private Instant createdAt;

    protected Budget() {
    }

    public Budget(User user, BankTransaction.Category category, BigDecimal monthlyLimit, Instant createdAt) {
        this.user = user;
        this.category = category;
        this.monthlyLimitPaise = Money.toPaise(monthlyLimit);
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public User getUser() { return user; }
    public BankTransaction.Category getCategory() { return category; }
    public BigDecimal getMonthlyLimit() { return Money.toRupees(monthlyLimitPaise); }
    public void setMonthlyLimit(BigDecimal monthlyLimit) { this.monthlyLimitPaise = Money.toPaise(monthlyLimit); }
    public Instant getCreatedAt() { return createdAt; }
}
