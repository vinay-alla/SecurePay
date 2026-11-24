package com.securepay.service;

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

    public AccountService(AccountRepository accounts, UserRepository users, LedgerService ledger, AlertService alerts,
                          AuditService audit, SecureRandom random, Clock clock) {
        this.accounts = accounts;
        this.users = users;
        this.ledger = ledger;
        this.alerts = alerts;
        this.audit = audit;
        this.random = random;
        this.clock = clock;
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

    private Account owned(Long userId, Long accountId) {
        return accounts.findById(accountId)
                .filter(a -> a.isOwnedBy(userId))
                .orElseThrow(() -> ApiException.notFound("Account not found"));
    }
}
