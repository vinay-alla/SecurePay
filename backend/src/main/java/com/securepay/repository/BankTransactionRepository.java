package com.securepay.repository;

import com.securepay.model.BankTransaction;
import com.securepay.model.RiskLevel;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface BankTransactionRepository extends JpaRepository<BankTransaction, Long> {

    @Query("""
            select t from BankTransaction t
            where t.fromAccount.id in :accountIds or t.toAccount.id in :accountIds
            order by t.createdAt desc, t.id desc
            """)
    Page<BankTransaction> findForAccounts(@Param("accountIds") Collection<Long> accountIds, Pageable pageable);

    @Query("""
            select t from BankTransaction t
            where (t.fromAccount.id = :accountId or t.toAccount.id = :accountId)
              and t.createdAt >= :start and t.createdAt < :end
            order by t.createdAt asc, t.id asc
            """)
    List<BankTransaction> findForAccountBetween(@Param("accountId") Long accountId,
                                                @Param("start") Instant start,
                                                @Param("end") Instant end);

    @Query("""
            select t from BankTransaction t
            where (t.fromAccount.id in :accountIds or t.toAccount.id in :accountIds)
              and t.createdAt >= :since and t.status = com.securepay.model.BankTransaction.Status.COMPLETED
            order by t.createdAt asc
            """)
    List<BankTransaction> findCompletedForAccountsSince(@Param("accountIds") Collection<Long> accountIds,
                                                        @Param("since") Instant since);

    Page<BankTransaction> findByStatusOrderByCreatedAtAsc(BankTransaction.Status status, Pageable pageable);

    Page<BankTransaction> findAllByOrderByCreatedAtDesc(Pageable pageable);

    Page<BankTransaction> findByRiskLevelOrderByCreatedAtDesc(RiskLevel level, Pageable pageable);

    /** Recent completed outgoing amounts: the customer's normal spending baseline. */
    @Query("""
            select t.amount from BankTransaction t
            where t.initiatedBy.id = :userId and t.status = :status and t.type in :types
            order by t.createdAt desc
            """)
    List<BigDecimal> recentAmounts(@Param("userId") Long userId,
                                   @Param("status") BankTransaction.Status status,
                                   @Param("types") Collection<BankTransaction.Type> types,
                                   Pageable pageable);

    /** Sliding-window count used for velocity and failure checks. */
    @Query("""
            select count(t) from BankTransaction t
            where t.initiatedBy.id = :userId and t.createdAt >= :since and t.type in :types
              and t.status in :statuses
            """)
    long countSince(@Param("userId") Long userId,
                    @Param("since") Instant since,
                    @Param("types") Collection<BankTransaction.Type> types,
                    @Param("statuses") Collection<BankTransaction.Status> statuses);

    @Query("""
            select count(t) from BankTransaction t
            where t.initiatedBy.id = :userId and t.toAccount.id = :toAccountId
              and t.type = com.securepay.model.BankTransaction.Type.TRANSFER
              and t.status = com.securepay.model.BankTransaction.Status.COMPLETED
            """)
    long countCompletedTransfersTo(@Param("userId") Long userId, @Param("toAccountId") Long toAccountId);

    @Query("""
            select count(t) from BankTransaction t
            where t.initiatedBy.id = :userId and t.toAccount.id = :toAccountId and t.amount = :amount
              and t.createdAt >= :since and t.status in :statuses
            """)
    long countSimilarSince(@Param("userId") Long userId,
                           @Param("toAccountId") Long toAccountId,
                           @Param("amount") BigDecimal amount,
                           @Param("since") Instant since,
                           @Param("statuses") Collection<BankTransaction.Status> statuses);

    /** Money that has left (or is reserved to leave) an account since a point in time; used for daily limits. */
    @Query("""
            select coalesce(sum(t.amount), 0) from BankTransaction t
            where t.fromAccount.id = :accountId and t.createdAt >= :since and t.status in :statuses
              and t.type <> com.securepay.model.BankTransaction.Type.DEPOSIT
            """)
    BigDecimal sumOutgoingSince(@Param("accountId") Long accountId,
                                @Param("since") Instant since,
                                @Param("statuses") Collection<BankTransaction.Status> statuses);

    long countByStatus(BankTransaction.Status status);

    long countByRiskLevel(RiskLevel level);
}
