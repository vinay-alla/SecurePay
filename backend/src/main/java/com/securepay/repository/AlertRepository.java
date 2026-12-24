package com.securepay.repository;

import com.securepay.model.Alert;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;

public interface AlertRepository extends JpaRepository<Alert, Long> {
    Page<Alert> findByUserIdOrderByCreatedAtDesc(Long userId, Pageable pageable);

    long countByUserIdAndReadFalse(Long userId);

    Page<Alert> findBySeverityInOrderByCreatedAtDesc(Collection<Alert.Severity> severities, Pageable pageable);

    @Modifying
    @Transactional
    @Query("update Alert a set a.channels = 'IN_APP,EMAIL' where a.id = :id")
    void markEmailed(@Param("id") Long id);
}
