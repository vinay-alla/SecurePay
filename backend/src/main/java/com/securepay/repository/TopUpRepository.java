package com.securepay.repository;

import com.securepay.model.TopUp;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface TopUpRepository extends JpaRepository<TopUp, Long> {

    /** Locked, so the browser's confirmation and Razorpay's webhook cannot both credit the wallet. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from TopUp t where t.orderId = :orderId")
    Optional<TopUp> findForUpdate(@Param("orderId") String orderId);

    Optional<TopUp> findByUserIdAndIdempotencyKey(Long userId, String idempotencyKey);

    List<TopUp> findByUserIdOrderByCreatedAtDescIdDesc(Long userId, Pageable pageable);
}
