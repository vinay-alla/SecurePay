package com.securepay.repository;

import com.securepay.model.FraudCaseNote;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface FraudCaseNoteRepository extends JpaRepository<FraudCaseNote, Long> {
    List<FraudCaseNote> findByFraudCaseIdOrderByCreatedAtAsc(Long caseId);
}
