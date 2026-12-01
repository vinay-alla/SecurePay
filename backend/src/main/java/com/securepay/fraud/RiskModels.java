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

    public record MlPrediction(double probability, String modelVersion) {
    }

    public record RiskResult(int ruleScore, Double mlProbability, String modelVersion, int finalScore,
                             RiskLevel level, Decision decision, List<RiskSignal> signals,
                             Map<String, Object> features) {

        public String reasonsText() {
            if (signals.isEmpty()) return "No risk indicators detected";
            return String.join("\n", signals.stream().map(RiskSignal::asText).toList());
        }
    }
}
