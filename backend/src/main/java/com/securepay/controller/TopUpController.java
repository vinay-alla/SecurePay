package com.securepay.controller;

import com.securepay.payments.TopUpService;
import com.securepay.payments.TopUpService.TopUpView;
import com.securepay.security.AuthUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Adding money by card through Razorpay (test mode). See TopUpService for the flow. */
@RestController
public class TopUpController {

    public record StartTopUp(@NotNull Long accountId,
                             @NotNull @DecimalMin("1.00") @Digits(integer = 9, fraction = 2) BigDecimal amount) {
    }

    public record ConfirmTopUp(@NotBlank @Size(max = 64) String razorpayOrderId,
                               @NotBlank @Size(max = 64) String razorpayPaymentId,
                               @NotBlank @Size(max = 128) String razorpaySignature) {
    }

    private final TopUpService topups;

    public TopUpController(TopUpService topups) {
        this.topups = topups;
    }

    @GetMapping("/api/topups/config")
    public TopUpService.Config config() {
        return topups.config();
    }

    @GetMapping("/api/topups")
    public List<TopUpView> recent(@AuthenticationPrincipal AuthUser user) {
        return topups.recent(user.id());
    }

    @PostMapping("/api/topups")
    public TopUpView start(@AuthenticationPrincipal AuthUser user, @RequestHeader("Idempotency-Key") String idemKey,
                           @Valid @RequestBody StartTopUp req) {
        return topups.start(user.id(), idemKey, req.accountId(), req.amount());
    }

    @PostMapping("/api/topups/{id}/confirm")
    public TopUpView confirm(@AuthenticationPrincipal AuthUser user, @PathVariable Long id, @Valid @RequestBody ConfirmTopUp req) {
        return topups.confirm(user.id(), id, req.razorpayOrderId(), req.razorpayPaymentId(), req.razorpaySignature());
    }

    /** Called by Razorpay, not by a browser: no session; the signature on the raw body is the authentication. */
    @PostMapping(value = "/api/webhooks/razorpay", consumes = "application/json")
    public Map<String, String> webhook(@RequestBody byte[] body,
                                       @RequestHeader(value = "X-Razorpay-Signature", required = false) String signature,
                                       @RequestHeader(value = "X-Razorpay-Event-Id", required = false) String eventId) {
        return Map.of("result", topups.webhook(body, signature, eventId));
    }
}
