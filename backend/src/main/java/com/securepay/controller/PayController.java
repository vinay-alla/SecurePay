package com.securepay.controller;

import com.securepay.dto.AccountDtos.AccountDto;
import com.securepay.dto.PayDtos.*;
import com.securepay.dto.TransactionDtos.TransactionResult;
import com.securepay.security.AuthUser;
import com.securepay.service.PayService;
import com.securepay.service.PinService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Payment-app API: Pay IDs, payee lookup, PIN, paying, money requests and contacts. */
@RestController
@RequestMapping("/api/pay")
public class PayController {

    private final PayService pay;
    private final PinService pins;

    public PayController(PayService pay, PinService pins) {
        this.pay = pay;
        this.pins = pins;
    }

    @GetMapping("/profile")
    public PayProfile profile(@AuthenticationPrincipal AuthUser user) {
        return pay.profile(user.id());
    }

    @PutMapping("/primary-account")
    public PayProfile primary(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody PrimaryAccountRequest req) {
        return pay.setPrimaryAccount(user.id(), req.accountId());
    }

    @PutMapping("/pin")
    public Map<String, String> setPin(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody SetPinRequest req) {
        pins.setPin(user.id(), req.pin(), req.password());
        return Map.of("message", "Payment PIN saved");
    }

    /** Check balance, payment-app style: the PIN is required to see it. */
    @PostMapping("/balance")
    public List<AccountDto> balance(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody PinRequest req) {
        pins.authorize(user.id(), req.pin());
        return pay.balances(user.id());
    }

    @GetMapping("/resolve")
    public Payee resolve(@AuthenticationPrincipal AuthUser user, @RequestParam String to) {
        return pay.resolve(user.id(), to);
    }

    @PostMapping
    public ResponseEntity<TransactionResult> pay(@AuthenticationPrincipal AuthUser user,
                                                 @RequestHeader("Idempotency-Key") String idemKey,
                                                 @RequestHeader(value = "X-Device-Id", required = false) String deviceId,
                                                 @Valid @RequestBody PayRequest req) {
        return TransactionController.respond(pay.pay(user.id(), deviceId, idemKey, req));
    }

    @GetMapping("/requests")
    public RequestsView requests(@AuthenticationPrincipal AuthUser user) {
        return pay.requestsFor(user.id());
    }

    @PostMapping("/requests")
    @ResponseStatus(HttpStatus.CREATED)
    public RequestDto request(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody RequestMoney req) {
        return pay.requestMoney(user.id(), req);
    }

    @PostMapping("/requests/{id}/pay")
    public ResponseEntity<TransactionResult> payRequest(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                                                        @RequestHeader("Idempotency-Key") String idemKey,
                                                        @RequestHeader(value = "X-Device-Id", required = false) String deviceId,
                                                        @Valid @RequestBody PayRequestPayment req) {
        return TransactionController.respond(pay.payRequest(user.id(), deviceId, idemKey, id, req));
    }

    @PostMapping("/requests/{id}/decline")
    public RequestDto decline(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return pay.decline(user.id(), id);
    }

    @PostMapping("/requests/{id}/cancel")
    public RequestDto cancel(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return pay.cancel(user.id(), id);
    }

    @GetMapping("/contacts")
    public List<Contact> contacts(@AuthenticationPrincipal AuthUser user) {
        return pay.contacts(user.id());
    }

    @GetMapping("/contacts/{userId}")
    public ContactThread thread(@AuthenticationPrincipal AuthUser user, @PathVariable Long userId) {
        return pay.thread(user.id(), userId);
    }

    @PostMapping("/contacts/{userId}/block")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void block(@AuthenticationPrincipal AuthUser user, @PathVariable Long userId) {
        pay.block(user.id(), userId);
    }

    @DeleteMapping("/contacts/{userId}/block")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unblock(@AuthenticationPrincipal AuthUser user, @PathVariable Long userId) {
        pay.unblock(user.id(), userId);
    }

    @PostMapping("/contacts/{userId}/report")
    public Map<String, Object> report(@AuthenticationPrincipal AuthUser user, @PathVariable Long userId,
                                      @Valid @RequestBody ReportPayeeRequest req) {
        long total = pay.report(user.id(), userId, req);
        return Map.of("message", "Reported and blocked. Thank you for helping keep SecurePay safe.", "totalReports", total);
    }
}
