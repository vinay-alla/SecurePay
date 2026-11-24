package com.securepay.repository;

import com.securepay.model.ScheduledPayment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface ScheduledPaymentRepository extends JpaRepository<ScheduledPayment, Long> {
    List<ScheduledPayment> findByUserIdOrderByNextRunAtAsc(Long userId);

    @Query("select s.id from ScheduledPayment s where s.status = com.securepay.model.ScheduledPayment.Status.ACTIVE and s.nextRunAt <= :now order by s.nextRunAt asc")
    List<Long> findDueIds(@Param("now") Instant now);
}
