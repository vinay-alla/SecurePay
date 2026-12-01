package com.securepay.controller;

import com.securepay.dto.AccountDtos.BillerDto;
import com.securepay.dto.TransactionDtos.BillPaymentRequest;
import com.securepay.dto.TransactionDtos.MerchantPaymentRequest;
import com.securepay.dto.TransactionDtos.TransactionResult;
import com.securepay.model.ScheduledPayment;
import com.securepay.security.AuthUser;
import com.securepay.service.AccountService;
import com.securepay.service.CardService;
import com.securepay.service.CardService.CardDto;
import com.securepay.service.CardService.CreateCardRequest;
import com.securepay.service.CardService.UpdateCardRequest;
import com.securepay.service.ScheduleService;
import com.securepay.service.ScheduleService.ScheduleDto;
import com.securepay.service.ScheduleService.ScheduleRequest;
import com.securepay.service.TransactionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Bill and merchant payments, virtual cards and scheduled transfers. */
@RestController
@RequestMapping("/api")
public class PaymentController {

    private final TransactionService transactions;
    private final AccountService accounts;
    private final CardService cards;
    private final ScheduleService schedules;
    private final com.securepay.service.PinService pins;

    public PaymentController(TransactionService transactions, AccountService accounts, CardService cards,
                             ScheduleService schedules, com.securepay.service.PinService pins) {
        this.transactions = transactions;
        this.accounts = accounts;
        this.cards = cards;
        this.schedules = schedules;
        this.pins = pins;
    }

    @GetMapping("/payments/merchants")
    public List<BillerDto> merchants() {
        return accounts.merchants();
    }

    @PostMapping("/payments/bill")
    public ResponseEntity<TransactionResult> payBill(@AuthenticationPrincipal AuthUser user,
                                                     @RequestHeader("Idempotency-Key") String idemKey,
                                                     @RequestHeader(value = "X-Device-Id", required = false) String deviceId,
                                                     @RequestHeader(value = com.securepay.service.PinService.HEADER, required = false) String pin,
                                                     @Valid @RequestBody BillPaymentRequest req) {
        pins.requireIfSet(user.id(), pin);
        return TransactionController.respond(transactions.payBill(user.id(), deviceId, idemKey, req));
    }

    @PostMapping("/payments/merchant")
    public ResponseEntity<TransactionResult> payMerchant(@AuthenticationPrincipal AuthUser user,
                                                         @RequestHeader("Idempotency-Key") String idemKey,
                                                         @RequestHeader(value = "X-Device-Id", required = false) String deviceId,
                                                         @RequestHeader(value = com.securepay.service.PinService.HEADER, required = false) String pin,
                                                         @Valid @RequestBody MerchantPaymentRequest req) {
        pins.requireIfSet(user.id(), pin);
        return TransactionController.respond(transactions.payMerchant(user.id(), deviceId, idemKey, req));
    }

    @GetMapping("/cards")
    public List<CardDto> cards(@AuthenticationPrincipal AuthUser user) {
        return cards.list(user.id());
    }

    @PostMapping("/cards")
    @ResponseStatus(HttpStatus.CREATED)
    public CardDto createCard(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody CreateCardRequest req) {
        return cards.create(user.id(), req);
    }

    @PatchMapping("/cards/{id}")
    public CardDto updateCard(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                              @Valid @RequestBody UpdateCardRequest req) {
        return cards.update(user.id(), id, req);
    }

    @GetMapping("/schedules")
    public List<ScheduleDto> schedules(@AuthenticationPrincipal AuthUser user) {
        return schedules.list(user.id());
    }

    @PostMapping("/schedules")
    @ResponseStatus(HttpStatus.CREATED)
    public ScheduleDto createSchedule(@AuthenticationPrincipal AuthUser user,
                                      @RequestHeader(value = "X-Device-Id", required = false) String deviceId,
                                      @Valid @RequestBody ScheduleRequest req) {
        return schedules.create(user.id(), deviceId, req);
    }

    @PatchMapping("/schedules/{id}")
    public ScheduleDto setScheduleStatus(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                                         @RequestParam ScheduledPayment.Status status) {
        return schedules.setStatus(user.id(), id, status);
    }
}
