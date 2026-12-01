package com.securepay.repository;

import com.securepay.model.PayeeReport;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PayeeReportRepository extends JpaRepository<PayeeReport, Long> {

    long countByReportedUserId(Long reportedUserId);

    boolean existsByReporterIdAndReportedUserId(Long reporterId, Long reportedUserId);
}
