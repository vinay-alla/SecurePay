package com.securepay.dto;

import com.securepay.model.PayeeReport;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Payment-app API: Pay IDs, payees, requests and contacts. */
public final class PayDtos {

    private PayDtos() {
    }

    public record PayProfile(String payId, String phone, String name, boolean pinSet, Long primaryAccountId,
                             String primaryAccountNumber, String qrPayload) {
    }

    public record SetPinRequest(@NotBlank @Pattern(regexp = "\\d{4,6}", message = "The PIN must be 4 to 6 digits") String pin,
                                @NotBlank String password) {
    }

    public record PinRequest(@NotBlank @Size(max = 6) String pin) {
    }

    public record PrimaryAccountRequest(@NotNull Long accountId) {
    }

    /**
     * A resolved payee as shown on the confirmation screen. warningLevel is NONE, CAUTION or DANGER and
     * warnings explains why, so the customer sees the risk before entering the PIN.
     */
    public record Payee(Long userId, String name, String payId, String maskedAccount, boolean merchant,
                        String merchantCategory, boolean verified, boolean newPayee, long reportCount, boolean blocked,
                        String warningLevel, List<String> warnings) {
    }

    /** to may be a Pay ID (name@securepay), a 10-digit phone number or an SP account number. */
    public record PayRequest(
            @NotBlank @Size(max = 60) String to,
            @NotNull @DecimalMin("1.00") @DecimalMax(value = "200000.00", message = "Maximum is 2,00,000 per payment")
            @Digits(integer = 15, fraction = 2) BigDecimal amount,
            @Size(max = 120) String note,
            Long fromAccountId,
            Long cardId,
            @NotBlank @Size(max = 6) String pin) {
    }

    public record RequestMoney(
            @NotBlank @Size(max = 60) String from,
            @NotNull @DecimalMin("1.00") @DecimalMax(value = "100000.00", message = "Maximum is 1,00,000 per request")
            @Digits(integer = 15, fraction = 2) BigDecimal amount,
            @Size(max = 120) String note) {
    }

    public record PayRequestPayment(@NotBlank @Size(max = 6) String pin, Long fromAccountId) {
    }

    public record RequestDto(Long id, String direction, Long otherUserId, String otherName, String otherPayId,
                             BigDecimal amount, String note, String status, Long transactionId, Instant createdAt,
                             Instant expiresAt, boolean otherIsNew, long otherReportCount) {
    }

    public record RequestsView(List<RequestDto> incoming, List<RequestDto> outgoing, long pendingIncoming) {
    }

    public record Contact(Long userId, String name, String payId, boolean merchant, BigDecimal lastAmount,
                          String lastDirection, Instant lastAt, int paymentCount, boolean blocked) {
    }

    public record ContactThread(Payee contact, List<TransactionDtos.TransactionDto> payments, List<RequestDto> requests) {
    }

    public record ReportPayeeRequest(@NotNull PayeeReport.Reason reason, @Size(max = 500) String details) {
    }
}
