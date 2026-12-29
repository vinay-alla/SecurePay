package com.securepay.fraud;

import com.securepay.model.Account;
import com.securepay.model.BankTransaction;
import com.securepay.model.RiskAssessment.Decision;
import com.securepay.model.RiskLevel;
import com.securepay.model.User;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class RiskModels {

    private RiskModels() {
    }

    /** Everything the engine needs to know about the transaction being assessed. */
    public record RiskContext(User user, Account from, Account to, BigDecimal amount, BankTransaction.Type type,
                              BankTransaction.Category category, String deviceId, Instant now,
                              java.util.Set<Long> senderAccountIds, com.securepay.model.Card card,
                              boolean collectRequest) {
    }

    /** One reason that added points to the score. */
    public record RiskSignal(String code, String label, int points, String detail) {
        public String asText() {
            return "+" + points + " " + label + ": " + detail;
        }
    }

    /** One feature that pushed the model towards fraud, from its SHAP value. */
    public record ModelReason(String feature, String label, String detail, double shap) {
        /** Stored on its own line after the rule reasons; this prefix tells them apart. */
        public static final String PREFIX = "ML ";

        public String asText() {
            return PREFIX + label + ": " + detail;
        }
    }

    public record MlPrediction(double probability, String modelVersion, boolean flagged, List<ModelReason> reasons) {
    }

    public record RiskResult(int ruleScore, Double mlProbability, String modelVersion, int finalScore,
                             RiskLevel level, Decision decision, List<RiskSignal> signals,
                             List<ModelReason> modelReasons, Map<String, Object> features) {

        private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

        /** The model's input as JSON, stored so that the payment can become a training example later. */
        public String featuresJson() {
            try {
                return JSON.writeValueAsString(features);
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                throw new IllegalStateException(e); // plain numbers and names always serialise
            }
        }

        public String reasonsText() {
            List<String> lines = new java.util.ArrayList<>(signals.isEmpty()
                    ? List.of("No risk indicators detected") : signals.stream().map(RiskSignal::asText).toList());
            modelReasons.forEach(r -> lines.add(r.asText()));
            return String.join("\n", lines);
        }
    }
}
