package com.securepay.dto;

import com.securepay.model.AuditLog;
import com.securepay.model.FraudRule;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class AdminDtos {

    private AdminDtos() {
    }

    public record StatsDto(long customers, long accounts, long transactions, Map<String, Long> byStatus,
                           Map<String, Long> byRiskLevel, BigDecimal totalCustomerBalance) {
    }

    public record CustomerDto(Long id, String fullName, String email, String status, boolean locked,
                              Instant createdAt, List<AccountDtos.AccountDto> accounts) {
    }

    public record RuleDto(Long id, String code, String kind, String name, String description, int points,
                          BigDecimal threshold, boolean enabled, Instant updatedAt) {
        public static RuleDto of(FraudRule r) {
            return new RuleDto(r.getId(), r.getCode(), r.getKind().name(), r.getName(), r.getDescription(),
                    r.getPoints(), r.getThreshold(), r.isEnabled(), r.getUpdatedAt());
        }
    }

    public record UpdateRuleRequest(@Min(0) @Max(100) Integer points, @PositiveOrZero BigDecimal threshold,
                                    Boolean enabled) {
    }

    public record AuditLogDto(Long id, String actor, String action, String target, String details,
                              String ipAddress, Instant createdAt) {
        public static AuditLogDto of(AuditLog a) {
            return new AuditLogDto(a.getId(), a.getActor(), a.getAction(), a.getTarget(), a.getDetails(),
                    a.getIpAddress(), a.getCreatedAt());
        }
    }

    /** Result of checking the ledger against stored balances. */
    public record ReconciliationDto(boolean balanced, BigDecimal totalDebits, BigDecimal totalCredits,
                                    BigDecimal sumOfAllBalances, List<String> problems, Instant checkedAt) {
    }
}
