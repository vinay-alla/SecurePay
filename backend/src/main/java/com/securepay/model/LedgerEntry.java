package com.securepay.model;

import com.securepay.ledger.Money;
import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;

import java.math.BigDecimal;
import java.time.Instant;

/** One side of a double-entry posting. Entries are never updated or deleted. */
@Entity
@Immutable
@Table(name = "ledger_entries")
public class LedgerEntry {

    public enum Direction { DEBIT, CREDIT }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transaction_id")
    private BankTransaction transaction;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id")
    private Account account;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Direction direction;

    @Column(nullable = false)
    private long amountPaise;

    @Column(nullable = false)
    private long balanceAfterPaise;

    @Column(nullable = false)
    private Instant createdAt;

    protected LedgerEntry() {
    }

    /** Creating an entry is what moves the account's balance, so neither can happen without the other. */
    public LedgerEntry(BankTransaction transaction, Account account, Direction direction, Instant createdAt) {
        this.transaction = transaction;
        this.account = account;
        this.direction = direction;
        this.amountPaise = transaction.getAmountPaise();
        this.createdAt = createdAt;
        account.apply(this);
        this.balanceAfterPaise = account.getBalancePaise();
    }

    public Long getId() { return id; }
    public BankTransaction getTransaction() { return transaction; }
    public Account getAccount() { return account; }
    public Direction getDirection() { return direction; }
    public BigDecimal getAmount() { return Money.toRupees(amountPaise); }
    public BigDecimal getBalanceAfter() { return Money.toRupees(balanceAfterPaise); }
    public long getAmountPaise() { return amountPaise; }
    public Instant getCreatedAt() { return createdAt; }
}
