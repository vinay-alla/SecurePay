package com.securepay.config;

import com.securepay.model.RiskAssessment.Decision;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Business metrics for Prometheus (scraped from /actuator/prometheus, charted in Grafana):
 * <ul>
 *   <li>{@code securepay_payment_duration_seconds}: end-to-end time of an outgoing payment, by type and final status</li>
 *   <li>{@code securepay_risk_score}: distribution of final risk scores (0-100)</li>
 *   <li>{@code securepay_risk_decisions_total}: engine decisions; HOLD + DECLINE over all is the block rate</li>
 *   <li>{@code securepay_risk_assessment_duration_seconds} and {@code securepay_ml_duration_seconds}: where the time goes</li>
 * </ul>
 */
@Component
public class PaymentMetrics {

    private final MeterRegistry registry;
    private final DistributionSummary riskScore;
    private final Map<Decision, Counter> decisions = new EnumMap<>(Decision.class);
    private final Timer riskAssessment;
    private final Map<String, Timer> paymentTimers = new ConcurrentHashMap<>();
    private final Map<String, Timer> mlTimers = new ConcurrentHashMap<>();

    public PaymentMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.riskScore = DistributionSummary.builder("securepay.risk.score")
                .description("Final risk score of assessed payments")
                .serviceLevelObjectives(10, 20, 30, 40, 50, 60, 70, 80, 90, 100)
                .minimumExpectedValue(1.0).maximumExpectedValue(100.0)
                .register(registry);
        for (Decision d : Decision.values()) {
            decisions.put(d, Counter.builder("securepay.risk.decisions")
                    .description("Risk engine decisions").tag("decision", d.name()).register(registry));
        }
        this.riskAssessment = Timer.builder("securepay.risk.assessment.duration")
                .description("Time spent in the hybrid risk engine (rules, behaviour and ML)").register(registry);
    }

    public void recordDecision(int score, Decision decision) {
        riskScore.record(score);
        decisions.get(decision).increment();
    }

    public void recordRiskAssessment(long nanos) {
        riskAssessment.record(Duration.ofNanos(nanos));
    }

    public void recordPayment(String type, String status, long nanos) {
        paymentTimers.computeIfAbsent(type + '|' + status, k -> Timer.builder("securepay.payment.duration")
                        .description("End-to-end processing time of an outgoing payment")
                        .tag("type", type).tag("status", status).register(registry))
                .record(Duration.ofNanos(nanos));
    }

    public void recordMlCall(String outcome, long nanos) {
        mlTimers.computeIfAbsent(outcome, k -> Timer.builder("securepay.ml.duration")
                        .description("Calls to the ML service's /predict").tag("outcome", outcome).register(registry))
                .record(Duration.ofNanos(nanos));
    }
}
