package com.securepay.dto;

import com.securepay.model.FraudCase;
import com.securepay.model.FraudCaseNote;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

public final class CaseDtos {

    private CaseDtos() {
    }

    public record CaseDto(Long id, String caseNumber, String source, String priority, String status, Integer riskScore,
                          String summary, String assignedTo, String resolution, String resolutionNote,
                          Long transactionId, String transactionReference, String transactionStatus,
                          Long customerId, String customerName, String customerEmail,
                          Instant createdAt, Instant updatedAt, Instant resolvedAt) {
        public static CaseDto of(FraudCase c) {
            var t = c.getTransaction();
            return new CaseDto(c.getId(), c.getCaseNumber(), c.getSource().name(), c.getPriority().name(),
                    c.getStatus().name(), c.getRiskScore(), c.getSummary(), c.getAssignedTo(),
                    c.getResolution() == null ? null : c.getResolution().name(), c.getResolutionNote(),
                    t == null ? null : t.getId(), t == null ? null : t.getReference(),
                    t == null ? null : t.getStatus().name(),
                    c.getCustomer().getId(), c.getCustomer().getFullName(), c.getCustomer().getEmail(),
                    c.getCreatedAt(), c.getUpdatedAt(), c.getResolvedAt());
        }
    }

    public record NoteDto(Long id, String author, String note, Instant createdAt) {
        public static NoteDto of(FraudCaseNote n) {
            return new NoteDto(n.getId(), n.getAuthor(), n.getNote(), n.getCreatedAt());
        }
    }

    public record CaseDetail(CaseDto fraudCase, TransactionDtos.TransactionDetail transaction, List<NoteDto> notes,
                             List<CaseDto> otherCasesForCustomer, List<TransactionDtos.TransactionDto> recentActivity) {
    }

    public record AssignRequest(@NotBlank @Size(max = 160) String analystEmail) {
    }

    public record NoteRequest(@NotBlank @Size(max = 2000) String note) {
    }

    public record ResolveRequest(@NotNull FraudCase.Resolution resolution, @NotBlank @Size(max = 1000) String note,
                                 Boolean freezeAccounts) {
    }

    public record CaseStats(long open, long confirmedFraud, long falsePositives, long customerErrors,
                            Double holdPrecision) {
    }
}
