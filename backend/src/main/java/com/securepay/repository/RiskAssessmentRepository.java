package com.securepay.repository;

import com.securepay.model.FraudCase;
import com.securepay.model.RiskAssessment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface RiskAssessmentRepository extends JpaRepository<RiskAssessment, Long> {
    Optional<RiskAssessment> findByTransactionId(Long transactionId);

    record LabelledFeatures(Long transactionId, String features, FraudCase.Resolution resolution) {
    }

    /** What the model was asked about each payment that an analyst has answered for, oldest answer first. */
    @Query("""
            select new com.securepay.repository.RiskAssessmentRepository$LabelledFeatures(a.transaction.id, a.features, c.resolution)
            from FraudCase c join RiskAssessment a on a.transaction = c.transaction
            where c.resolution in :answers and a.features is not null order by c.resolvedAt, c.id
            """)
    List<LabelledFeatures> findLabelled(@Param("answers") Collection<FraudCase.Resolution> answers);
}
