package com.securepay.service;

import com.securepay.ledger.Money;
import com.securepay.dto.AccountDtos.AccountDto;
import com.securepay.dto.AdminDtos.*;
import com.securepay.dto.AlertDto;
import com.securepay.dto.PageDto;
import com.securepay.model.Account;
import com.securepay.model.Alert;
import com.securepay.model.BankTransaction;
import com.securepay.model.RiskLevel;
import com.securepay.model.User;
import com.securepay.repository.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class AdminService {

    private final UserRepository users;
    private final AccountRepository accounts;
    private final BankTransactionRepository txns;
    private final LedgerEntryRepository ledger;
    private final AuditLogRepository auditLogs;
    private final AlertRepository alerts;
    private final Clock clock;

    public AdminService(UserRepository users, AccountRepository accounts, BankTransactionRepository txns,
                        LedgerEntryRepository ledger, AuditLogRepository auditLogs, AlertRepository alerts, Clock clock) {
        this.users = users;
        this.accounts = accounts;
        this.txns = txns;
        this.ledger = ledger;
        this.auditLogs = auditLogs;
        this.alerts = alerts;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public StatsDto stats() {
        Map<String, Long> byStatus = new LinkedHashMap<>();
        for (BankTransaction.Status s : BankTransaction.Status.values()) byStatus.put(s.name(), txns.countByStatus(s));
        Map<String, Long> byRisk = new LinkedHashMap<>();
        for (RiskLevel l : RiskLevel.values()) byRisk.put(l.name(), txns.countByRiskLevel(l));
        return new StatsDto(users.countByRole(User.Role.CUSTOMER), accounts.count() - 1, txns.count(),
                byStatus, byRisk, Money.toRupees(accounts.sumCustomerBalancesPaise()));
    }

    @Transactional(readOnly = true)
    public PageDto<CustomerDto> customers(int page, int size) {
        Instant now = clock.instant();
        var result = users.findAll(PageDto.request(page, size, 100, Sort.by("id")));
        // One query for everybody's accounts, not one per customer.
        Map<Long, List<AccountDto>> byOwner = accounts.findByUserIdInOrderByIdAsc(result.map(User::getId).getContent()).stream()
                .collect(Collectors.groupingBy(a -> a.getUser().getId(), Collectors.mapping(AccountDto::of, Collectors.toList())));
        return PageDto.of(result, u -> new CustomerDto(u.getId(), u.getFullName(), u.getEmail(), u.getStatus().name(),
                u.isLocked(now), u.getCreatedAt(),
                byOwner.getOrDefault(u.getId(), List.of())));
    }

    @Transactional(readOnly = true)
    public PageDto<AuditLogDto> auditLogs(String action, int page, int size) {
        PageRequest pr = PageDto.request(page, size, 200);
        var result = action == null || action.isBlank()
                ? auditLogs.findAllByOrderByCreatedAtDescIdDesc(pr)
                : auditLogs.findByActionOrderByCreatedAtDescIdDesc(action.trim().toUpperCase(), pr);
        return PageDto.of(result, AuditLogDto::of);
    }

    /** Recent WARNING/CRITICAL customer alerts, as a live fraud feed for analysts. */
    @Transactional(readOnly = true)
    public PageDto<AlertDto> fraudAlerts(int page, int size) {
        return PageDto.of(alerts.findBySeverityInOrderByCreatedAtDesc(
                List.of(Alert.Severity.WARNING, Alert.Severity.CRITICAL), PageDto.request(page, size, 100)),
                AlertDto::of);
    }

    /**
     * Checks the books:
     * 1. total debits == total credits (every posting was balanced);
     * 2. each account's stored balance == its ledger credits - debits;
     * 3. the sum of every balance (including the system cash account) is zero;
     * 4. no customer account has more held than it holds.
     */
    @Transactional(readOnly = true)
    public ReconciliationDto reconcile() {
        List<String> problems = new ArrayList<>();
        BigDecimal debits = Money.toRupees(ledger.totalDebitsPaise());
        BigDecimal credits = Money.toRupees(ledger.totalCreditsPaise());
        if (debits.compareTo(credits) != 0) {
            problems.add("Total debits " + debits + " do not equal total credits " + credits);
        }
        Map<Long, BigDecimal> ledgerBalance = new HashMap<>();
        for (Object[] row : ledger.totalsByAccount()) {
            long paise = ((Number) row[1]).longValue() - ((Number) row[2]).longValue();
            ledgerBalance.put(((Number) row[0]).longValue(), Money.toRupees(paise));
        }
        for (Account a : accounts.findAll()) {
            BigDecimal expected = ledgerBalance.getOrDefault(a.getId(), BigDecimal.ZERO);
            if (a.getBalance().compareTo(expected) != 0) {
                problems.add(a.getAccountNumber() + ": stored balance " + a.getBalance() + " but ledger says " + expected);
            }
            if (!a.isSystemAccount() && a.getHeldBalance().compareTo(a.getBalance()) > 0) {
                problems.add(a.getAccountNumber() + ": held " + a.getHeldBalance() + " exceeds balance " + a.getBalance());
            }
        }
        BigDecimal sum = Money.toRupees(accounts.sumAllBalancesPaise());
        if (sum.signum() != 0) {
            problems.add("Sum of all balances is " + sum + " (should be 0)");
        }
        return new ReconciliationDto(problems.isEmpty(), debits, credits, sum, problems, clock.instant());
    }
}
