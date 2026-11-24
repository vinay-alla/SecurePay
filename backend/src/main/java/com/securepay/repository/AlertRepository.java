package com.securepay.repository;

import com.securepay.model.Alert;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;

public interface AlertRepository extends JpaRepository<Alert, Long> {
    Page<Alert> findByUserIdOrderByCreatedAtDesc(Long userId, Pageable pageable);

    long countByUserIdAndReadFalse(Long userId);

    Page<Alert> findBySeverityInOrderByCreatedAtDesc(Collection<Alert.Severity> severities, Pageable pageable);
}
