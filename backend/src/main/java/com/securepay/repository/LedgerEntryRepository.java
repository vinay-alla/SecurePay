package com.securepay.repository;

import com.securepay.model.LedgerEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.math.BigDecimal;
import java.util.List;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    List<LedgerEntry> findByTransactionIdOrderByIdAsc(Long transactionId);

    @Query("select coalesce(sum(e.amount), 0) from LedgerEntry e where e.direction = com.securepay.model.LedgerEntry.Direction.DEBIT")
    BigDecimal totalDebits();

    @Query("select coalesce(sum(e.amount), 0) from LedgerEntry e where e.direction = com.securepay.model.LedgerEntry.Direction.CREDIT")
    BigDecimal totalCredits();

    /** Net credits per account. Each row is [accountId (Long), credits (BigDecimal), debits (BigDecimal)]. */
    @Query("""
            select e.account.id,
                   sum(case when e.direction = com.securepay.model.LedgerEntry.Direction.CREDIT then e.amount else 0 end),
                   sum(case when e.direction = com.securepay.model.LedgerEntry.Direction.DEBIT then e.amount else 0 end)
            from LedgerEntry e group by e.account.id
            """)
    List<Object[]> totalsByAccount();
}
