package com.securepay.fraud;

import com.securepay.dto.AdminDtos.RuleDto;
import com.securepay.dto.AdminDtos.UpdateRuleRequest;
import com.securepay.exception.ApiException;
import com.securepay.model.FraudRule;
import com.securepay.model.RiskAssessment.Decision;
import com.securepay.model.RiskLevel;
import com.securepay.repository.FraudRuleRepository;
import com.securepay.service.AuditService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Reads and updates the admin-configurable rules stored in the fraud_rules table. */
@Service
public class FraudRuleService {

    private final FraudRuleRepository repo;
    private final AuditService audit;
    private final Clock clock;

    public FraudRuleService(FraudRuleRepository repo, AuditService audit, Clock clock) {
        this.repo = repo;
        this.audit = audit;
        this.clock = clock;
    }

    /** Snapshot of all rules keyed by code. Small table, so we just read it each time. */
    public Rules current() {
        return new Rules(repo.findAll().stream().collect(Collectors.toMap(FraudRule::getCode, Function.identity())));
    }

    @Transactional(readOnly = true)
    public List<RuleDto> list() {
        return repo.findAllByOrderByIdAsc().stream().map(RuleDto::of).toList();
    }

    @Transactional
    public RuleDto update(String adminEmail, Long id, UpdateRuleRequest req) {
        FraudRule rule = repo.findById(id).orElseThrow(() -> ApiException.notFound("Rule not found"));
        String before = describe(rule);
        if (req.points() != null) rule.setPoints(req.points());
        if (req.threshold() != null) rule.setThreshold(req.threshold());
        if (req.enabled() != null) rule.setEnabled(req.enabled());
        rule.setUpdatedAt(clock.instant());

        Rules after = current();
        int verify = after.threshold("THRESHOLD_VERIFY", 30);
        int hold = after.threshold("THRESHOLD_HOLD", 60);
        int decline = after.threshold("THRESHOLD_DECLINE", 80);
        if (!(verify < hold && hold < decline && decline <= 100)) {
            throw ApiException.badRequest("Risk thresholds must satisfy verify < hold < decline <= 100");
        }
        audit.log(adminEmail, "RULE_UPDATED", rule.getCode(), "before: " + before + " | after: " + describe(rule));
        return RuleDto.of(rule);
    }

    private static String describe(FraudRule r) {
        return "points=" + r.getPoints() + ", threshold=" + r.getThreshold() + ", enabled=" + r.isEnabled();
    }

    /** Immutable view of the rule table used during one risk assessment. */
    public record Rules(Map<String, FraudRule> byCode) {

        public Optional<FraudRule> enabled(String code) {
            return Optional.ofNullable(byCode.get(code)).filter(FraudRule::isEnabled);
        }

        public int threshold(String code, int fallback) {
            FraudRule r = byCode.get(code);
            if (r == null || !r.isEnabled() || r.getThreshold() == null) {
                return r != null && !r.isEnabled() ? 101 : fallback; // disabled band = never reached
            }
            return r.getThreshold().intValue();
        }

        public BigDecimal thresholdValue(FraudRule r, String fallback) {
            return r.getThreshold() != null ? r.getThreshold() : new BigDecimal(fallback);
        }

        public RiskLevel level(int score) {
            if (score >= threshold("THRESHOLD_DECLINE", 80)) return RiskLevel.CRITICAL;
            if (score >= threshold("THRESHOLD_HOLD", 60)) return RiskLevel.HIGH;
            if (score >= threshold("THRESHOLD_VERIFY", 30)) return RiskLevel.MEDIUM;
            return RiskLevel.LOW;
        }

        public static Decision decisionFor(RiskLevel level) {
            return switch (level) {
                case LOW -> Decision.APPROVE;
                case MEDIUM -> Decision.VERIFY;
                case HIGH -> Decision.HOLD;
                case CRITICAL -> Decision.DECLINE;
            };
        }
    }
}
