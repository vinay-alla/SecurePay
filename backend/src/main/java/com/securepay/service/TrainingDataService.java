package com.securepay.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.model.FraudCase.Resolution;
import com.securepay.repository.RiskAssessmentRepository;
import com.securepay.repository.RiskAssessmentRepository.LabelledFeatures;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Turns analysts' decisions into training data for the fraud model: what the model was asked about a payment, and
 * whether it turned out to be fraud. Contains no name, account, reference or free text, so the file identifies nobody.
 */
@Service
public class TrainingDataService {

    /** The order and names in ml-service/training/features.py. */
    private static final List<String> FEATURES = List.of("amount", "avg_amount", "amount_to_avg_ratio", "history_count",
            "txn_count_10min", "failed_last_hour", "account_age_days", "new_device", "new_beneficiary", "hour",
            "balance_ratio", "type", "category");
    private static final List<Resolution> ANSWERS = List.of(Resolution.CONFIRMED_FRAUD, Resolution.FALSE_POSITIVE);

    private final RiskAssessmentRepository assessments;
    private final AuditService audit;
    private final ObjectMapper json;

    public TrainingDataService(RiskAssessmentRepository assessments, AuditService audit, ObjectMapper json) {
        this.assessments = assessments;
        this.audit = audit;
        this.json = json;
    }

    /** One line per reviewed payment, oldest answer first. */
    @Transactional
    public String csv(String analystEmail) {
        // A payment can have several cases, such as a dispute after an approval. The latest answer is the right one.
        Map<Long, LabelledFeatures> latest = new LinkedHashMap<>();
        for (LabelledFeatures row : assessments.findLabelled(ANSWERS)) {
            latest.remove(row.transactionId());
            latest.put(row.transactionId(), row);
        }
        audit.log(analystEmail, "TRAINING_DATA_EXPORTED", null, latest.size() + " reviewed payment(s)");
        return String.join(",", FEATURES) + ",is_fraud\n" + latest.values().stream().map(this::line).collect(Collectors.joining());
    }

    private String line(LabelledFeatures row) {
        try {
            JsonNode features = json.readTree(row.features());
            return FEATURES.stream().map(f -> features.path(f).asText()).collect(Collectors.joining(","))
                    + (row.resolution() == Resolution.CONFIRMED_FRAUD ? ",1\n" : ",0\n");
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Damaged features of transaction " + row.transactionId(), e);
        }
    }
}
