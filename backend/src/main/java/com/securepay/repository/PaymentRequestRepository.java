package com.securepay.repository;

import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import com.securepay.model.PaymentRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface PaymentRequestRepository extends JpaRepository<PaymentRequest, Long> {

    List<PaymentRequest> findTop50ByPayerIdOrderByCreatedAtDesc(Long payerId);

    List<PaymentRequest> findTop50ByRequesterIdOrderByCreatedAtDesc(Long requesterId);

    /** SELECT ... FOR UPDATE, so one request can never be paid, declined or cancelled twice at once. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from PaymentRequest r where r.id = :id")
    Optional<PaymentRequest> findForUpdate(@Param("id") Long id);

    Optional<PaymentRequest> findByTransactionId(Long transactionId);

    long countByRequesterIdAndStatus(Long requesterId, PaymentRequest.Status status);

    long countByPayerIdAndStatus(Long payerId, PaymentRequest.Status status);

    @Query("""
            select r from PaymentRequest r
            where (r.requester.id = :a and r.payer.id = :b) or (r.requester.id = :b and r.payer.id = :a)
            order by r.createdAt desc
            """)
    List<PaymentRequest> findBetween(@Param("a") Long a, @Param("b") Long b);

    @Query("select r from PaymentRequest r where r.status = com.securepay.model.PaymentRequest.Status.PENDING and r.expiresAt < :now")
    List<PaymentRequest> findExpired(@Param("now") Instant now);
}
