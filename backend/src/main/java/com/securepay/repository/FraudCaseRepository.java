package com.securepay.repository;

import com.securepay.model.FraudCase;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface FraudCaseRepository extends JpaRepository<FraudCase, Long> {
    @Query("""
            select c from FraudCase c where c.status in :statuses
            order by case c.priority when com.securepay.model.FraudCase.Priority.CRITICAL then 0
                                     when com.securepay.model.FraudCase.Priority.HIGH then 1
                                     when com.securepay.model.FraudCase.Priority.MEDIUM then 2 else 3 end,
                     c.createdAt asc
            """)
    Page<FraudCase> findQueue(@Param("statuses") Collection<FraudCase.Status> statuses, Pageable pageable);

    List<FraudCase> findByTransactionId(Long transactionId);

    Optional<FraudCase> findFirstByTransactionIdAndStatusIn(Long transactionId, Collection<FraudCase.Status> statuses);

    long countByStatusIn(Collection<FraudCase.Status> statuses);

    long countByResolution(FraudCase.Resolution resolution);

    List<FraudCase> findByCustomerIdOrderByCreatedAtDesc(Long customerId);
}
