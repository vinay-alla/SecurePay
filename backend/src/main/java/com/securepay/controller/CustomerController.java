package com.securepay.controller;

import com.securepay.dto.AccountDtos.AddBeneficiaryRequest;
import com.securepay.dto.AccountDtos.BeneficiaryDto;
import com.securepay.dto.AlertDto;
import com.securepay.dto.PageDto;
import com.securepay.security.AuthUser;
import com.securepay.service.AlertService;
import com.securepay.service.AnalyticsService;
import com.securepay.service.BeneficiaryService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Beneficiaries, notifications and analytics for the signed-in customer. */
@RestController
@RequestMapping("/api")
public class CustomerController {

    private final BeneficiaryService beneficiaries;
    private final AlertService alerts;
    private final AnalyticsService analytics;

    public CustomerController(BeneficiaryService beneficiaries, AlertService alerts, AnalyticsService analytics) {
        this.beneficiaries = beneficiaries;
        this.alerts = alerts;
        this.analytics = analytics;
    }

    @GetMapping("/beneficiaries")
    public List<BeneficiaryDto> beneficiaries(@AuthenticationPrincipal AuthUser user) {
        return beneficiaries.list(user.id());
    }

    @PostMapping("/beneficiaries")
    @ResponseStatus(HttpStatus.CREATED)
    public BeneficiaryDto addBeneficiary(@AuthenticationPrincipal AuthUser user,
                                         @Valid @RequestBody AddBeneficiaryRequest req) {
        return beneficiaries.add(user.id(), req);
    }

    @DeleteMapping("/beneficiaries/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteBeneficiary(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        beneficiaries.delete(user.id(), id);
    }

    @GetMapping("/alerts")
    public PageDto<AlertDto> alerts(@AuthenticationPrincipal AuthUser user,
                                    @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "20") int size) {
        return alerts.list(user.id(), page, size);
    }

    @GetMapping("/alerts/unread-count")
    public Map<String, Long> unread(@AuthenticationPrincipal AuthUser user) {
        return Map.of("count", alerts.unreadCount(user.id()));
    }

    @PostMapping("/alerts/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markRead(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        alerts.markRead(user.id(), id);
    }

    @PostMapping("/alerts/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markAllRead(@AuthenticationPrincipal AuthUser user) {
        alerts.markAllRead(user.id());
    }

    @GetMapping("/analytics/summary")
    public AnalyticsService.Summary summary(@AuthenticationPrincipal AuthUser user,
                                            @RequestParam(defaultValue = "30") int days) {
        return analytics.summary(user.id(), days);
    }
}
