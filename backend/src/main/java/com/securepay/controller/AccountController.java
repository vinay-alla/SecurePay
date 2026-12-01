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

    public AccountController(AccountService accounts, TransactionService transactions, com.securepay.service.PinService pins) {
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
        pins.requireIfSet(user.id(), pin);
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

    @GetMapping("/{id}/statement")
    public ResponseEntity<String> statement(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                                            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        if (to.isBefore(from) || from.plusDays(366).isBefore(to)) {
            return ResponseEntity.badRequest().body("Choose a date range of at most one year");
        }
        String csv = transactions.statementCsv(user.id(), id, from, to);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"statement-" + from + "-to-" + to + ".csv\"")
                .contentType(new MediaType("text", "csv"))
                .body(csv);
    }
}
