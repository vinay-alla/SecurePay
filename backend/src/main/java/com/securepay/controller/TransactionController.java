package com.securepay.controller;

import java.time.LocalDate;
import java.math.BigDecimal;
import org.springframework.format.annotation.DateTimeFormat;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Pattern;
import com.securepay.repository.TransactionSearch;
import com.securepay.model.BankTransaction;
import com.securepay.dto.PageDto;
import com.securepay.dto.TransactionDtos.*;
import com.securepay.security.AuthUser;
import com.securepay.service.TransactionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/transactions")
public class TransactionController {

    private final TransactionService transactions;
    private final com.securepay.service.PinService pins;

    public TransactionController(TransactionService transactions, com.securepay.service.PinService pins) {
        this.transactions = transactions;
        this.pins = pins;
    }

    /**
     * Send money. The client must send a unique Idempotency-Key per transfer attempt and reuse it on retries,
     * so a double click or network retry never moves money twice.
     */
    @PostMapping("/transfer")
    public ResponseEntity<TransactionResult> transfer(@AuthenticationPrincipal AuthUser user,
                                                      @RequestHeader("Idempotency-Key") String idemKey,
                                                      @RequestHeader(value = "X-Device-Id", required = false) String deviceId,
                                                      @RequestHeader(value = com.securepay.service.PinService.HEADER, required = false) String pin,
                                                      @Valid @RequestBody TransferRequest req) {
        pins.authorize(user.id(), pin);
        return respond(transactions.transfer(user.id(), deviceId, idemKey, req));
    }

    @PostMapping("/{id}/verify")
    public TransactionResult verify(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                                    @Valid @RequestBody VerifyOtpRequest req) {
        return transactions.verifyOtp(user.id(), id, req.otp());
    }

    @PostMapping("/{id}/resend-otp")
    public TransactionResult resendOtp(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return transactions.resendOtp(user.id(), id);
    }

    @GetMapping
    public PageDto<TransactionDto> history(@AuthenticationPrincipal AuthUser user,
                                           @RequestParam(required = false) @Size(max = 100) String q,
                                           @RequestParam(required = false) BankTransaction.Type type,
                                           @RequestParam(required = false) BankTransaction.Status status,
                                           @RequestParam(required = false) @Pattern(regexp = "DEBIT|CREDIT") String direction,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                           @RequestParam(required = false) @PositiveOrZero BigDecimal min,
                                           @RequestParam(required = false) @PositiveOrZero BigDecimal max,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "20") int size) {
        return transactions.history(user.id(), new TransactionSearch(q, type, status, direction, from, to, min, max, null), page, size);
    }

    @GetMapping("/{id}")
    public TransactionDetail detail(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return transactions.detailForCustomer(user.id(), id);
    }

    /** FAILED (a mandatory check failed) is returned as 422 so clients can treat it as an error. */
    static ResponseEntity<TransactionResult> respond(TransactionResult result) {
        HttpStatus status = "FAILED".equals(result.transaction().status()) && !result.replayed()
                ? HttpStatus.UNPROCESSABLE_ENTITY : HttpStatus.OK;
        return ResponseEntity.status(status).body(result);
    }
}
