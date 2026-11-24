package com.securepay.controller;

import com.securepay.dto.AccountDtos.AccountDto;
import com.securepay.dto.AccountDtos.StatusChangeRequest;
import com.securepay.dto.AdminDtos.*;
import com.securepay.dto.AlertDto;
import com.securepay.dto.PageDto;
import com.securepay.dto.TransactionDtos.*;
import com.securepay.fraud.FraudRuleService;
import com.securepay.model.BankTransaction;
import com.securepay.model.RiskLevel;
import com.securepay.security.AuthUser;
import com.securepay.service.AccountService;
import com.securepay.service.AdminService;
import com.securepay.service.TransactionService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Fraud analyst / administrator API. Every route requires ROLE_ADMIN (see SecurityConfig). */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final AdminService admin;
    private final TransactionService transactions;
    private final AccountService accounts;
    private final FraudRuleService rules;

    public AdminController(AdminService admin, TransactionService transactions, AccountService accounts,
                           FraudRuleService rules) {
        this.admin = admin;
        this.transactions = transactions;
        this.accounts = accounts;
        this.rules = rules;
    }

    @GetMapping("/stats")
    public StatsDto stats() {
        return admin.stats();
    }

    @GetMapping("/customers")
    public PageDto<CustomerDto> customers(@RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int size) {
        return admin.customers(page, size);
    }

    @PatchMapping("/accounts/{id}/status")
    public AccountDto setAccountStatus(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                                       @Valid @RequestBody StatusChangeRequest req) {
        return accounts.adminSetStatus(user.email(), id, req.status(), req.reason());
    }

    @GetMapping("/transactions")
    public PageDto<TransactionDto> transactions(@RequestParam(required = false) BankTransaction.Status status,
                                                @RequestParam(required = false) RiskLevel riskLevel,
                                                @RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = "20") int size) {
        return transactions.adminList(status, riskLevel, page, size);
    }

    @GetMapping("/transactions/{id}")
    public TransactionDetail transaction(@PathVariable Long id) {
        return transactions.adminDetail(id);
    }

    @PostMapping("/transactions/{id}/review")
    public TransactionResult review(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                                    @Valid @RequestBody ReviewDecisionRequest req) {
        return transactions.review(user.email(), id, req.approve(), req.note());
    }

    @GetMapping("/alerts")
    public PageDto<AlertDto> fraudAlerts(@RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "30") int size) {
        return admin.fraudAlerts(page, size);
    }

    @GetMapping("/rules")
    public List<RuleDto> rules() {
        return rules.list();
    }

    @PatchMapping("/rules/{id}")
    public RuleDto updateRule(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                              @Valid @RequestBody UpdateRuleRequest req) {
        return rules.update(user.email(), id, req);
    }

    @GetMapping("/audit-logs")
    public PageDto<AuditLogDto> auditLogs(@RequestParam(required = false) String action,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "50") int size) {
        return admin.auditLogs(action, page, size);
    }

    @GetMapping("/reconciliation")
    public ReconciliationDto reconcile() {
        return admin.reconcile();
    }
}
