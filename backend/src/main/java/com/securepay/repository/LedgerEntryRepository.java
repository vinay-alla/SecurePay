package com.securepay.repository;

import org.springframework.data.repository.query.Param;
import java.util.Optional;
import java.time.Instant;
import com.securepay.model.LedgerEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.math.BigDecimal;
import java.util.List;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    List<LedgerEntry> findByTransactionIdOrderByIdAsc(Long transactionId);

    @Query("select coalesce(sum(e.amountPaise), 0) from LedgerEntry e where e.direction = com.securepay.model.LedgerEntry.Direction.DEBIT")
    long totalDebitsPaise();

    @Query("select coalesce(sum(e.amountPaise), 0) from LedgerEntry e where e.direction = com.securepay.model.LedgerEntry.Direction.CREDIT")
    long totalCreditsPaise();

    /** Net credits per account. Each row is [accountId, credits in paise, debits in paise]. */
    @Query("""
            select e.account.id,
                   sum(case when e.direction = com.securepay.model.LedgerEntry.Direction.CREDIT then e.amountPaise else 0L end),
                   sum(case when e.direction = com.securepay.model.LedgerEntry.Direction.DEBIT then e.amountPaise else 0L end)
            from LedgerEntry e group by e.account.id
            """)
    List<Object[]> totalsByAccount();

    /** Every movement on an account in a period, oldest first: the body of a statement. */
    @Query("""
            select e from LedgerEntry e join fetch e.transaction t
            left join fetch t.fromAccount f left join fetch f.user left join fetch t.toAccount o left join fetch o.user
            where e.account.id = :accountId and e.createdAt >= :start and e.createdAt < :end
            order by e.createdAt asc, e.id asc
            """)
    List<LedgerEntry> findForStatement(@Param("accountId") Long accountId, @Param("start") Instant start, @Param("end") Instant end);

    /** Balance at a moment: every credit minus every debit before it. The opening balance of a statement. */
    @Query("""
            select coalesce(sum(case when e.direction = com.securepay.model.LedgerEntry.Direction.CREDIT
                                     then e.amountPaise else -e.amountPaise end), 0)
            from LedgerEntry e where e.account.id = :accountId and e.createdAt < :before
            """)
    long balanceBefore(@Param("accountId") Long accountId, @Param("before") Instant before);
}
