package com.securepay.service;

import com.securepay.ledger.Money;
import com.securepay.dto.AccountDtos.AccountDto;
import com.securepay.exception.ApiException;
import com.securepay.ledger.LedgerService;
import com.securepay.model.Account;
import com.securepay.model.Alert;
import com.securepay.model.User;
import com.securepay.repository.AccountRepository;
import com.securepay.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.List;

@Service
public class AccountService {

    private static final int MAX_ACCOUNTS_PER_USER = 5;

    private final AccountRepository accounts;
    private final UserRepository users;
    private final LedgerService ledger;
    private final AlertService alerts;
    private final AuditService audit;
    private final SecureRandom random;
    private final Clock clock;
    private final com.securepay.fraud.FraudRuleService ruleService;
    private final com.securepay.repository.BankTransactionRepository txns;
    private final com.securepay.config.SecurePayProperties props;

    public AccountService(AccountRepository accounts, UserRepository users, LedgerService ledger, AlertService alerts,
                          AuditService audit, SecureRandom random, Clock clock,
                          com.securepay.fraud.FraudRuleService ruleService,
                          com.securepay.repository.BankTransactionRepository txns,
                          com.securepay.config.SecurePayProperties props) {
        this.accounts = accounts;
        this.users = users;
        this.ledger = ledger;
        this.alerts = alerts;
        this.audit = audit;
        this.random = random;
        this.clock = clock;
        this.ruleService = ruleService;
        this.txns = txns;
        this.props = props;
    }

    @Transactional
    public AccountDto create(Long userId, Account.Type type) {
        if (type == Account.Type.SYSTEM) throw ApiException.badRequest("Choose SAVINGS or CURRENT");
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        if (accounts.findByUserIdOrderByIdAsc(userId).size() >= MAX_ACCOUNTS_PER_USER) {
            throw ApiException.badRequest("You can have at most " + MAX_ACCOUNTS_PER_USER + " accounts");
        }
        return AccountDto.of(open(user, type));
    }

    /** Opens an account with a unique number like SP4821937605. Also used during registration. */
    public Account open(User user, Account.Type type) {
        String number;
        do {
            number = "SP" + String.format("%010d", (long) (random.nextDouble() * 10_000_000_000L));
        } while (accounts.existsByAccountNumber(number));
        Account account = accounts.save(new Account(number, user, type, false, clock.instant()));
        audit.log(user.getEmail(), "ACCOUNT_CREATED", number, "type=" + type);
        return account;
    }

    @Transactional(readOnly = true)
    public List<AccountDto> listMine(Long userId) {
        return accounts.findByUserIdOrderByIdAsc(userId).stream().map(AccountDto::of).toList();
    }

    @Transactional(readOnly = true)
    public AccountDto getMine(Long userId, Long accountId) {
        return AccountDto.of(owned(userId, accountId));
    }

    /** Emergency lock: the customer can freeze their own account. Only an administrator can unfreeze it. */
    @Transactional
    public AccountDto freezeMine(Long userId, Long accountId) {
        Account account = owned(userId, accountId);
        ledger.lock(account);
        if (account.getStatus() != Account.Status.ACTIVE) {
            throw ApiException.conflict("Account is already " + account.getStatus().name().toLowerCase());
        }
        account.setStatus(Account.Status.FROZEN);
        alerts.notify(account.getUser(), "ACCOUNT_FROZEN", Alert.Severity.WARNING,
                "Outgoing transactions from " + account.getAccountNumber()
                        + " are disabled. Contact support to unfreeze it.", null);
        audit.log(account.getUser().getEmail(), "ACCOUNT_FROZEN", account.getAccountNumber(), "by customer (emergency lock)");
        return AccountDto.of(account);
    }

    @Transactional
    public AccountDto adminSetStatus(String adminEmail, Long accountId, Account.Status status, String reason) {
        Account account = accounts.findById(accountId)
                .filter(a -> !a.isSystemAccount())
                .orElseThrow(() -> ApiException.notFound("Account not found"));
        ledger.lock(account);
        Account.Status before = account.getStatus();
        if (before == Account.Status.CLOSED) throw ApiException.conflict("Closed accounts cannot be changed");
        if (status == Account.Status.CLOSED
                && (account.getBalance().signum() != 0 || account.getHeldBalance().signum() != 0)) {
            throw ApiException.conflict("Only an account with zero balance and no held funds can be closed");
        }
        account.setStatus(status);
        alerts.notify(account.getUser(), "ACCOUNT_" + status.name(), Alert.Severity.WARNING,
                "Your account " + account.getAccountNumber() + " is now " + status.name().toLowerCase()
                        + " (changed by SecurePay). Reason: " + reason, null);
        audit.log(adminEmail, "ACCOUNT_STATUS_CHANGED", account.getAccountNumber(),
                before + " -> " + status + ", reason: " + reason);
        return AccountDto.of(account);
    }

    @Transactional(readOnly = true)
    public com.securepay.dto.AccountDtos.LimitsDto limits(Long userId, Long accountId) {
        return limitsDto(owned(userId, accountId));
    }

    /** Customers can only tighten limits; anything above the bank-wide limit is rejected by the server. */
    @Transactional
    public com.securepay.dto.AccountDtos.LimitsDto updateLimits(Long userId, Long accountId,
                                                                com.securepay.dto.AccountDtos.LimitsRequest req) {
        Account a = owned(userId, accountId);
        var rules = ruleService.current();
        check("Per-transaction", req.perTxnLimit(), rules.enabled("PER_TXN_LIMIT"));
        check("Daily", req.dailyLimit(), rules.enabled("DAILY_LIMIT"));
        check("Monthly", req.monthlyLimit(), rules.enabled("MONTHLY_LIMIT"));
        if (req.perTxnLimit() != null && req.dailyLimit() != null && req.perTxnLimit().compareTo(req.dailyLimit()) > 0) {
            throw ApiException.badRequest("The per-transaction limit cannot be higher than the daily limit");
        }
        if (req.dailyLimit() != null && req.monthlyLimit() != null && req.dailyLimit().compareTo(req.monthlyLimit()) > 0) {
            throw ApiException.badRequest("The daily limit cannot be higher than the monthly limit");
        }
        String before = a.getPerTxnLimit() + "/" + a.getDailyLimit() + "/" + a.getMonthlyLimit();
        a.setPerTxnLimit(req.perTxnLimit());
        a.setDailyLimit(req.dailyLimit());
        a.setMonthlyLimit(req.monthlyLimit());
        audit.log(a.getUser().getEmail(), "LIMITS_UPDATED", a.getAccountNumber(),
                "per-txn/daily/monthly " + before + " -> " + req.perTxnLimit() + "/" + req.dailyLimit() + "/" + req.monthlyLimit());
        return limitsDto(a);
    }

    private static void check(String label, java.math.BigDecimal value,
                              java.util.Optional<com.securepay.model.FraudRule> bankRule) {
        bankRule.map(com.securepay.model.FraudRule::getThreshold).ifPresent(bank -> {
            if (value != null && value.compareTo(bank) > 0) {
                throw ApiException.badRequest(label + " limit cannot be higher than the bank limit of " + bank.toPlainString());
            }
        });
    }

    private com.securepay.dto.AccountDtos.LimitsDto limitsDto(Account a) {
        var rules = ruleService.current();
        java.time.ZoneId zone = props.zone();
        java.time.LocalDate today = java.time.LocalDate.now(clock.withZone(zone));
        var statuses = java.util.EnumSet.of(com.securepay.model.BankTransaction.Status.COMPLETED,
                com.securepay.model.BankTransaction.Status.HELD, com.securepay.model.BankTransaction.Status.PENDING_VERIFICATION);
        return new com.securepay.dto.AccountDtos.LimitsDto(a.getId(), a.getPerTxnLimit(), a.getDailyLimit(), a.getMonthlyLimit(),
                rules.enabled("PER_TXN_LIMIT").map(com.securepay.model.FraudRule::getThreshold).orElse(null),
                rules.enabled("DAILY_LIMIT").map(com.securepay.model.FraudRule::getThreshold).orElse(null),
                rules.enabled("MONTHLY_LIMIT").map(com.securepay.model.FraudRule::getThreshold).orElse(null),
                Money.toRupees(txns.sumOutgoingPaiseSince(a.getId(), today.atStartOfDay(zone).toInstant(), statuses)),
                Money.toRupees(txns.sumOutgoingPaiseSince(a.getId(), today.withDayOfMonth(1).atStartOfDay(zone).toInstant(), statuses)));
    }

    @Transactional(readOnly = true)
    public List<com.securepay.dto.AccountDtos.BillerDto> merchants() {
        return accounts.findByMerchantCategoryIsNotNullOrderByIdAsc().stream()
                .map(com.securepay.dto.AccountDtos.BillerDto::of).toList();
    }

    private Account owned(Long userId, Long accountId) {
        return accounts.findById(accountId)
                .filter(a -> a.isOwnedBy(userId))
                .orElseThrow(() -> ApiException.notFound("Account not found"));
    }
}
