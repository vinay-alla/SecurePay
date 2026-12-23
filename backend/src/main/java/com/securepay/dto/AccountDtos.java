package com.securepay.dto;

import com.securepay.model.Account;
import com.securepay.model.Beneficiary;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.Instant;

public final class AccountDtos {

    private AccountDtos() {
    }

    public record CreateAccountRequest(@NotNull Account.Type type) {
    }

    public record AccountDto(Long id, String accountNumber, String type, BigDecimal balance, BigDecimal heldBalance,
                             BigDecimal availableBalance, String status, String ownerName, Instant createdAt) {
        public static AccountDto of(Account a) {
            return new AccountDto(a.getId(), a.getAccountNumber(), a.getType().name(), a.getBalance(),
                    a.getHeldBalance(), a.getAvailableBalance(), a.getStatus().name(),
                    a.getUser() == null ? "SecurePay" : a.getUser().getFullName(), a.getCreatedAt());
        }
    }

    /** Virtual deposit or withdrawal. Amount must be positive with at most 2 decimal places. */
    public record MoneyRequest(
            @NotNull @DecimalMin(value = "0.01") @DecimalMax(value = "1000000.00", message = "Maximum is 10,00,000 per request")
            @Digits(integer = 15, fraction = 2) BigDecimal amount,
            @Size(max = 255) String description) {
    }

    public record AddBeneficiaryRequest(
            @NotBlank @Size(max = 20) String accountNumber,
            @NotBlank @Size(max = 80) String nickname) {
    }

    public record BeneficiaryDto(Long id, String accountNumber, String nickname, String holderName, Instant createdAt) {
        public static BeneficiaryDto of(Beneficiary b, String holderName) {
            return new BeneficiaryDto(b.getId(), b.getAccountNumber(), b.getNickname(), holderName, b.getCreatedAt());
        }
    }

    /** Customer-chosen limits; null clears a limit (falls back to the bank's). */
    public record LimitsRequest(
            @DecimalMin("1.00") @Digits(integer = 15, fraction = 2) BigDecimal perTxnLimit,
            @DecimalMin("1.00") @Digits(integer = 15, fraction = 2) BigDecimal dailyLimit,
            @DecimalMin("1.00") @Digits(integer = 15, fraction = 2) BigDecimal monthlyLimit) {
    }

    public record LimitsDto(Long accountId, BigDecimal perTxnLimit, BigDecimal dailyLimit, BigDecimal monthlyLimit,
                            BigDecimal bankPerTxnLimit, BigDecimal bankDailyLimit, BigDecimal bankMonthlyLimit,
                            BigDecimal usedToday, BigDecimal usedThisMonth) {
    }

    public record BillerDto(String accountNumber, String name, String category, String country, boolean international) {
        public static BillerDto of(Account a) {
            return new BillerDto(a.getAccountNumber(), a.getUser().getFullName(), a.getMerchantCategory(),
                    a.getMerchantCountry(), a.isForeignMerchant());
        }
    }

    public record StatusChangeRequest(@NotNull Account.Status status, @NotBlank @Size(max = 255) String reason) {
    }
}
