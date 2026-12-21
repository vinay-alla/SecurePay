package com.securepay.repository;

import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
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

public interface BankTransactionRepository extends JpaRepository<BankTransaction, Long>,
        JpaSpecificationExecutor<BankTransaction> {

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
            select t.amountPaise from BankTransaction t
            where t.initiatedBy.id = :userId and t.status = :status and t.type in :types
            order by t.createdAt desc
            """)
    List<Long> recentAmountsPaise(@Param("userId") Long userId,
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
            where t.initiatedBy.id = :userId and t.toAccount.id = :toAccountId and t.amountPaise = :amountPaise
              and t.createdAt >= :since and t.status in :statuses
            """)
    long countSimilarSince(@Param("userId") Long userId,
                           @Param("toAccountId") Long toAccountId,
                           @Param("amountPaise") long amountPaise,
                           @Param("since") Instant since,
                           @Param("statuses") Collection<BankTransaction.Status> statuses);

    /** Money that has left (or is reserved to leave) an account since a point in time; used for daily limits. */
    @Query("""
            select coalesce(sum(t.amountPaise), 0) from BankTransaction t
            where t.fromAccount.id = :accountId and t.createdAt >= :since and t.status in :statuses
              and t.type not in (com.securepay.model.BankTransaction.Type.DEPOSIT, com.securepay.model.BankTransaction.Type.REVERSAL)
            """)
    long sumOutgoingPaiseSince(@Param("accountId") Long accountId,
                                @Param("since") Instant since,
                                @Param("statuses") Collection<BankTransaction.Status> statuses);

    /** Direct return flow: the recipient paid one of the sender's accounts recently. */
    @Query("""
            select count(t) from BankTransaction t
            where t.fromAccount.id = :recipientId and t.toAccount.id in :senderAccountIds
              and t.status = com.securepay.model.BankTransaction.Status.COMPLETED and t.createdAt >= :since
            """)
    long countDirectReturnFlow(@Param("recipientId") Long recipientId,
                               @Param("senderAccountIds") Collection<Long> senderAccountIds,
                               @Param("since") Instant since);

    /** Two-hop return flow: recipient -> some account -> one of the sender's accounts. */
    @Query("""
            select count(t2) from BankTransaction t1, BankTransaction t2
            where t1.fromAccount.id = :recipientId and t2.fromAccount.id = t1.toAccount.id
              and t2.toAccount.id in :senderAccountIds
              and t1.status = com.securepay.model.BankTransaction.Status.COMPLETED
              and t2.status = com.securepay.model.BankTransaction.Status.COMPLETED
              and t1.createdAt >= :since and t2.createdAt >= :since
            """)
    long countTwoHopReturnFlow(@Param("recipientId") Long recipientId,
                               @Param("senderAccountIds") Collection<Long> senderAccountIds,
                               @Param("since") Instant since);

    /** Completed customer-to-customer movements touching any of the given accounts (fraud network graph). */
    @Query("""
            select t from BankTransaction t
            where (t.fromAccount.id in :accountIds or t.toAccount.id in :accountIds)
              and t.createdAt >= :since
              and t.type not in (com.securepay.model.BankTransaction.Type.DEPOSIT, com.securepay.model.BankTransaction.Type.WITHDRAWAL)
            """)
    List<BankTransaction> findMovementsTouching(@Param("accountIds") Collection<Long> accountIds,
                                                @Param("since") Instant since);

    @Query("select t from BankTransaction t where t.createdAt >= :start and t.createdAt < :end order by t.createdAt asc, t.id asc")
    List<BankTransaction> findAllBetween(@Param("start") Instant start, @Param("end") Instant end);

    List<BankTransaction> findByReversalOf(Long originalId);

    /** Money moved between two people's accounts, newest first (the "chat" thread on a contact). */
    @Query("""
            select t from BankTransaction t
            where (t.fromAccount.user.id = :a and t.toAccount.user.id = :b)
               or (t.fromAccount.user.id = :b and t.toAccount.user.id = :a)
            order by t.createdAt desc, t.id desc
            """)
    List<BankTransaction> findBetweenUsers(@Param("a") Long a, @Param("b") Long b, Pageable pageable);

    /** Has user A ever completed a payment to any account of user B? */
    @Query("""
            select count(t) from BankTransaction t
            where t.initiatedBy.id = :a and t.toAccount.user.id = :b
              and t.status = com.securepay.model.BankTransaction.Status.COMPLETED
            """)
    long countCompletedPaymentsToUser(@Param("a") Long a, @Param("b") Long b);

    @Query("""
            select t.id from BankTransaction t
            where t.status = com.securepay.model.BankTransaction.Status.PENDING_VERIFICATION and t.otpExpiresAt < :now
            """)
    List<Long> findExpiredPendingIds(@Param("now") Instant now);

    long countByStatus(BankTransaction.Status status);

    long countByRiskLevel(RiskLevel level);
}
