package com.securepay.dto;

import com.securepay.model.Account;
import com.securepay.model.BankTransaction;
import com.securepay.model.LedgerEntry;
import com.securepay.model.RiskAssessment;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

public final class TransactionDtos {

    private TransactionDtos() {
    }

    public record TransferRequest(
            @NotNull Long fromAccountId,
            @NotBlank @Size(max = 20) String toAccountNumber,
            @NotNull @DecimalMin(value = "0.01") @Digits(integer = 15, fraction = 2) BigDecimal amount,
            BankTransaction.Category category,
            @Size(max = 255) String description) {
    }

    public record BillPaymentRequest(
            @NotNull Long fromAccountId,
            @NotBlank @Size(max = 20) String billerAccountNumber,
            @NotBlank @Size(max = 40) @Pattern(regexp = "^[A-Za-z0-9-]+$", message = "Use letters, digits and dashes only") String consumerNumber,
            @NotNull @DecimalMin(value = "0.01") @Digits(integer = 15, fraction = 2) BigDecimal amount) {
    }

    /** Pay a merchant from an account, or with a virtual card (then the card's linked account is used). */
    public record MerchantPaymentRequest(
            @NotBlank @Size(max = 20) String merchantAccountNumber,
            @NotNull @DecimalMin(value = "0.01") @Digits(integer = 15, fraction = 2) BigDecimal amount,
            Long fromAccountId,
            Long cardId,
            @Size(max = 255) String description) {
    }

    public record ReverseRequest(@NotBlank @Size(max = 255) String reason) {
    }

    public record VerifyOtpRequest(@NotBlank @Pattern(regexp = "\\d{6}", message = "Enter the 6-digit code") String otp) {
    }

    public record ReviewDecisionRequest(@NotNull Boolean approve, @Size(max = 255) String note) {
    }

    /**
     * direction is relative to the viewer: DEBIT if money left one of their accounts, CREDIT if it arrived.
     * It is null in admin views.
     */
    public record TransactionDto(Long id, String reference, String type, String category, String status,
                                 BigDecimal amount, String direction, String fromAccountNumber, String fromName,
                                 String toAccountNumber, String toName, String description, Integer riskScore,
                                 String riskLevel, String failureReason, String initiatedBy, String reviewedBy,
                                 Instant createdAt, Instant completedAt, String merchantReference, Long cardId,
                                 Long reversalOf, boolean scheduled) {

        /**
         * The view for a customer. Someone who only received the money sees what arrived, not who at the sender's side
         * typed it in, its fraud score or why it was held: that would tell a scammer how to get past the checks.
         * Analyst names are never shown to customers.
         */
        public static TransactionDto forCustomer(BankTransaction t, Set<Long> viewerAccountIds) {
            TransactionDto d = of(t, viewerAccountIds);
            boolean sender = t.getFromAccount() != null && viewerAccountIds.contains(t.getFromAccount().getId());
            return new TransactionDto(d.id, d.reference, d.type, d.category, d.status, d.amount, d.direction,
                    d.fromAccountNumber, d.fromName, d.toAccountNumber, d.toName, d.description,
                    sender ? d.riskScore : null, sender ? d.riskLevel : null, sender ? d.failureReason : null,
                    sender ? d.initiatedBy : null, null, d.createdAt, d.completedAt, d.merchantReference, d.cardId,
                    d.reversalOf, d.scheduled);
        }

        /** The full view, for analysts. */
        public static TransactionDto of(BankTransaction t, Set<Long> viewerAccountIds) {
            String direction = null;
            if (viewerAccountIds != null) {
                direction = t.getFromAccount() != null && viewerAccountIds.contains(t.getFromAccount().getId())
                        ? "DEBIT" : "CREDIT";
            }
            return new TransactionDto(t.getId(), t.getReference(), t.getType().name(), t.getCategory().name(),
                    t.getStatus().name(), t.getAmount(), direction,
                    number(t.getFromAccount()), name(t.getFromAccount()),
                    number(t.getToAccount()), name(t.getToAccount()),
                    t.getDescription(), t.getRiskScore(), t.getRiskLevel() == null ? null : t.getRiskLevel().name(),
                    t.getFailureReason(), t.getInitiatedBy().getEmail(), t.getReviewedBy(),
                    t.getCreatedAt(), t.getCompletedAt(), t.getMerchantReference(), t.getCardId(),
                    t.getReversalOf(), t.getScheduledPaymentId() != null);
        }

        private static String number(Account a) {
            return a == null ? null : a.getAccountNumber();
        }

        private static String name(Account a) {
            if (a == null) return null;
            return a.getUser() == null ? "SecurePay Cash" : a.getUser().getFullName();
        }
    }

    /** reasons: rule and behaviour signals; modelReasons: the ML model's top SHAP reasons as "Label: detail". */
    public record RiskDto(int ruleScore, Double mlProbability, String modelVersion, int finalScore,
                          String level, String decision, List<String> reasons, List<String> modelReasons) {
        public static RiskDto of(RiskAssessment r) {
            List<String> lines = r.getReasons() == null || r.getReasons().isBlank()
                    ? List.of() : Arrays.asList(r.getReasons().split("\n"));
            String prefix = com.securepay.fraud.RiskModels.ModelReason.PREFIX;
            List<String> reasons = lines.stream().filter(l -> !l.startsWith(prefix)).toList();
            List<String> model = lines.stream().filter(l -> l.startsWith(prefix))
                    .map(l -> l.substring(prefix.length())).toList();
            return new RiskDto(r.getRuleScore(), r.getMlProbability(), r.getModelVersion(), r.getFinalScore(),
                    r.getRiskLevel().name(), r.getDecision().name(), reasons, model);
        }
    }

    public record LedgerEntryDto(String accountNumber, String direction, BigDecimal amount, BigDecimal balanceAfter,
                                 Instant createdAt) {
        public static LedgerEntryDto of(LedgerEntry e) {
            return new LedgerEntryDto(e.getAccount().getAccountNumber(), e.getDirection().name(), e.getAmount(),
                    e.getBalanceAfter(), e.getCreatedAt());
        }
    }

    /**
     * Response to any money movement request.
     * demoOtp is only filled in demo mode, standing in for an SMS that a real bank would send.
     */
    public record TransactionResult(TransactionDto transaction, RiskDto risk, String message, String demoOtp,
                                    boolean replayed) {
    }

    public record TransactionDetail(TransactionDto transaction, RiskDto risk, List<LedgerEntryDto> ledger) {
    }
}
