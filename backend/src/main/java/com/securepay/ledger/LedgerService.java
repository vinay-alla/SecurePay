package com.securepay.ledger;

import com.securepay.model.Account;
import com.securepay.model.BankTransaction;
import com.securepay.model.LedgerEntry;
import com.securepay.repository.LedgerEntryRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Objects;

/**
 * Double-entry bookkeeping. Every money movement writes exactly one DEBIT (money leaves an account)
 * and one CREDIT (money arrives) of the same amount, so total debits always equal total credits.
 *
 * Must be called inside an existing database transaction with the accounts already locked.
 */
@Service
public class LedgerService {

    private final LedgerEntryRepository entries;

    @PersistenceContext
    private EntityManager em;

    public LedgerService(LedgerEntryRepository entries) {
        this.entries = entries;
    }

    /**
     * Locks the given accounts (SELECT ... FOR UPDATE) and reloads their latest state.
     * Locks are always taken in ascending id order, so two transfers A->B and B->A can never deadlock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(Account... accounts) {
        Arrays.stream(accounts)
                .filter(Objects::nonNull)
                .distinct()
                .sorted(Comparator.comparing(Account::getId))
                .forEach(a -> em.refresh(a, LockModeType.PESSIMISTIC_WRITE));
    }

    /** Locks a transaction row so two requests cannot act on the same pending transaction at once. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(BankTransaction txn) {
        em.refresh(txn, LockModeType.PESSIMISTIC_WRITE);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void post(BankTransaction txn, Account debit, Account credit, Instant now) {
        BigDecimal amount = txn.getAmount();
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("Ledger amount must be positive");
        }
        if (debit.getId().equals(credit.getId())) {
            throw new IllegalArgumentException("Debit and credit account must differ");
        }
        // The system cash account represents the bank's own money and may go negative; customers may not.
        if (!debit.isSystemAccount() && debit.getBalance().compareTo(amount) < 0) {
            throw new IllegalStateException("Posting would overdraw account " + debit.getAccountNumber());
        }
        debit.setBalance(debit.getBalance().subtract(amount));
        credit.setBalance(credit.getBalance().add(amount));
        entries.save(new LedgerEntry(txn, debit, LedgerEntry.Direction.DEBIT, amount, debit.getBalance(), now));
        entries.save(new LedgerEntry(txn, credit, LedgerEntry.Direction.CREDIT, amount, credit.getBalance(), now));
    }
}
