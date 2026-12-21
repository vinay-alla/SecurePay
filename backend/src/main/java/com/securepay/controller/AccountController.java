package com.securepay.controller;

import com.securepay.dto.AccountDtos.AccountDto;
import com.securepay.dto.AccountDtos.CreateAccountRequest;
import com.securepay.dto.AccountDtos.MoneyRequest;
import com.securepay.dto.TransactionDtos.TransactionResult;
import com.securepay.security.AuthUser;
import com.securepay.service.AccountService;
import com.securepay.service.TransactionService;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/accounts")
public class AccountController {

    private final AccountService accounts;
    private final TransactionService transactions;
    private final com.securepay.service.PinService pins;

    private final com.securepay.service.StatementService statements;

    public AccountController(AccountService accounts, TransactionService transactions, com.securepay.service.PinService pins, com.securepay.service.StatementService statements) {
        this.statements = statements;
        this.accounts = accounts;
        this.transactions = transactions;
        this.pins = pins;
    }

    @GetMapping
    public List<AccountDto> list(@AuthenticationPrincipal AuthUser user) {
        return accounts.listMine(user.id());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AccountDto create(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody CreateAccountRequest req) {
        return accounts.create(user.id(), req.type());
    }

    @GetMapping("/{id}")
    public AccountDto get(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return accounts.getMine(user.id(), id);
    }

    @PostMapping("/{id}/deposit")
    public ResponseEntity<TransactionResult> deposit(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                                                     @RequestHeader("Idempotency-Key") String idemKey,
                                                     @Valid @RequestBody MoneyRequest req) {
        return TransactionController.respond(transactions.deposit(user.id(), idemKey, id, req));
    }

    @PostMapping("/{id}/withdraw")
    public ResponseEntity<TransactionResult> withdraw(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                                                      @RequestHeader("Idempotency-Key") String idemKey,
                                                      @RequestHeader(value = "X-Device-Id", required = false) String deviceId,
                                                      @RequestHeader(value = com.securepay.service.PinService.HEADER, required = false) String pin,
                                                      @Valid @RequestBody MoneyRequest req) {
        pins.authorize(user.id(), pin);
        return TransactionController.respond(transactions.withdraw(user.id(), deviceId, idemKey, id, req));
    }

    @PostMapping("/{id}/freeze")
    public AccountDto freeze(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return accounts.freezeMine(user.id(), id);
    }

    @GetMapping("/{id}/limits")
    public com.securepay.dto.AccountDtos.LimitsDto limits(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return accounts.limits(user.id(), id);
    }

    @PutMapping("/{id}/limits")
    public com.securepay.dto.AccountDtos.LimitsDto updateLimits(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                                                                @Valid @RequestBody com.securepay.dto.AccountDtos.LimitsRequest req) {
        return accounts.updateLimits(user.id(), id, req);
    }

    /** Statement from the ledger: opening balance, every movement with a running balance, closing balance. */
    @GetMapping("/{id}/statement")
    public ResponseEntity<byte[]> statement(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                                            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                            @RequestParam(defaultValue = "csv") @jakarta.validation.constraints.Pattern(regexp = "csv|pdf") String format) {
        var s = statements.build(user.id(), id, from, to);
        boolean pdf = "pdf".equals(format);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"statement-" + s.accountNumber() + "-" + from
                        + "-to-" + to + (pdf ? ".pdf" : ".csv") + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(pdf ? MediaType.APPLICATION_PDF : new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                .body(pdf ? statements.pdf(s) : statements.csv(s));
    }
}
