package com.securepay.service;

import com.securepay.dto.PayDtos.*;
import com.securepay.dto.TransactionDtos.MerchantPaymentRequest;
import com.securepay.dto.TransactionDtos.TransactionDto;
import com.securepay.dto.TransactionDtos.TransactionResult;
import com.securepay.dto.TransactionDtos.TransferRequest;
import com.securepay.exception.ApiException;
import com.securepay.model.*;
import com.securepay.repository.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The payment-app layer on top of the bank: pay anyone by Pay ID, phone number, account number or QR code,
 * request money, keep a chat-like history per contact, and block or report scammers.
 *
 * Every payment still goes through TransactionService, so limits, the risk engine, OTP/hold/decline,
 * the ledger and idempotency all apply. On top of that every payment needs the payment PIN.
 */
@Service
public class PayService {

    public static final String DOMAIN = "@securepay";
    private static final Duration REQUEST_TTL = Duration.ofDays(7);
    private static final int MAX_PENDING_REQUESTS = 10;

    private final UserRepository users;
    private final AccountRepository accounts;
    private final BankTransactionRepository txns;
    private final PaymentRequestRepository requests;
    private final BlockedContactRepository blocks;
    private final PayeeReportRepository reports;
    private final TransactionService transactions;
    private final PinService pins;
    private final FraudCaseService fraudCases;
    private final AlertService alerts;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;

    private final com.securepay.security.FieldCipher cipher;

    public PayService(UserRepository users, AccountRepository accounts, BankTransactionRepository txns,
                      PaymentRequestRepository requests, BlockedContactRepository blocks, PayeeReportRepository reports,
                      TransactionService transactions, PinService pins, FraudCaseService fraudCases,
                      AlertService alerts, AuditService audit, TransactionTemplate tx, Clock clock,
                      com.securepay.security.FieldCipher cipher) {
        this.cipher = cipher;
        this.users = users;
        this.accounts = accounts;
        this.txns = txns;
        this.requests = requests;
        this.blocks = blocks;
        this.reports = reports;
        this.transactions = transactions;
        this.pins = pins;
        this.fraudCases = fraudCases;
        this.alerts = alerts;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ identity

    /** Gives a user a unique Pay ID such as "asha.verma@securepay". Call inside a transaction. */
    public void assignPayId(User user) {
        if (user.getPayId() != null) return;
        String base = user.getEmail().split("@")[0].toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9.]", "");
        if (base.length() < 3) base = user.getFullName().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        if (base.length() < 3) base = "user" + user.getId();
        base = base.length() > 24 ? base.substring(0, 24) : base;
        String candidate = base + DOMAIN;
        for (int i = 2; users.existsByPayIdIgnoreCase(candidate); i++) {
            candidate = base + i + DOMAIN;
        }
        user.setPayId(candidate);
    }

    @Transactional(readOnly = true)
    public PayProfile profile(Long userId) {
        User u = user(userId);
        Account primary = receivingAccount(u);
        return new PayProfile(u.getPayId(), u.getPhone(), u.getFullName(), u.hasPin(),
                primary == null ? null : primary.getId(), primary == null ? null : primary.getAccountNumber(),
                "securepay://pay?to=" + (primary == null ? "" : primary.getAccountNumber()) + "&pa=" + u.getPayId());
    }

    @Transactional
    public PayProfile setPrimaryAccount(Long userId, Long accountId) {
        User u = user(userId);
        Account a = accounts.findById(accountId).filter(x -> x.isOwnedBy(userId))
                .orElseThrow(() -> ApiException.notFound("Account not found"));
        if (a.getStatus() == Account.Status.CLOSED) throw ApiException.badRequest("Closed accounts cannot receive money");
        u.setPrimaryAccountId(a.getId());
        audit.log(u.getEmail(), "PRIMARY_ACCOUNT_SET", a.getAccountNumber(), null);
        return profile(userId);
    }

    // ------------------------------------------------------------------ payee lookup

    /** Finds who "to" refers to and explains any risk before the customer enters their PIN. */
    @Transactional(readOnly = true)
    public Payee resolve(Long userId, String to) {
        Account target = targetAccount(to);
        if (target.isOwnedBy(userId)) {
            throw ApiException.badRequest("That is your own account. Use Accounts to move money between your accounts.");
        }
        return payeeView(userId, target);
    }

    private Payee payeeView(Long userId, Account target) {
        User owner = target.getUser();
        boolean merchant = target.isMerchant();
        long reportCount = reports.countByReportedUserId(owner.getId());
        boolean isNew = txns.countCompletedPaymentsToUser(userId, owner.getId()) == 0;
        boolean blocked = blocks.existsByUserIdAndBlockedUserId(userId, owner.getId());
        List<String> warnings = new ArrayList<>();
        String level = "NONE";
        if (reportCount > 0) {
            warnings.add("Reported as a scammer by " + reportCount + " SecurePay customer" + (reportCount > 1 ? "s" : "") + ". Do not pay unless you are sure.");
            level = "DANGER";
        }
        if (blocked) {
            warnings.add("You blocked this person.");
            level = "DANGER";
        }
        if (target.getStatus() == Account.Status.FROZEN) {
            warnings.add("This account is under review by SecurePay.");
            level = "DANGER";
        }
        if (isNew && !merchant) {
            warnings.add("You have never paid this person. Check the name matches who you expect.");
            if ("NONE".equals(level)) level = "CAUTION";
        }
        boolean verified = merchant || owner.isEmailVerified();
        return new Payee(owner.getId(), owner.getFullName(), owner.getPayId(), mask(target.getAccountNumber()), merchant,
                target.getMerchantCategory(), verified, isNew, reportCount, blocked, level, warnings);
    }

    // ------------------------------------------------------------------ paying

    /** PIN first (its own transaction so wrong attempts are recorded), then the normal payment pipeline. */
    public TransactionResult pay(Long userId, String deviceId, String idemKey, PayRequest req) {
        pins.authorize(userId, req.pin());
        record Target(Long accountId, String number, boolean merchant, boolean blocked, Long fromId) {
        }
        Target target = tx.execute(s -> {
            Account a = targetAccount(req.to());
            if (a.isOwnedBy(userId)) throw ApiException.badRequest("You cannot pay yourself");
            boolean blocked = blocks.existsByUserIdAndBlockedUserId(userId, a.getUser().getId());
            Long from = req.fromAccountId() != null ? req.fromAccountId() : Optional.ofNullable(receivingAccount(user(userId))).map(Account::getId).orElse(null);
            return new Target(a.getId(), a.getAccountNumber(), a.isMerchant(), blocked, from);
        });
        if (target.blocked()) throw ApiException.badRequest("You blocked this person. Unblock them from their profile to pay.");
        String note = req.note() == null || req.note().isBlank() ? null : req.note().trim();
        if (target.merchant()) {
            return transactions.payMerchant(userId, deviceId, idemKey,
                    new MerchantPaymentRequest(target.number(), req.amount(), req.cardId() == null ? target.fromId() : null, req.cardId(), note));
        }
        if (target.fromId() == null) throw ApiException.badRequest("Open an account first");
        return transactions.transfer(userId, deviceId, idemKey,
                new TransferRequest(target.fromId(), target.number(), req.amount(), BankTransaction.Category.TRANSFER, note));
    }

    /** Balance check, PhonePe-style: only after the PIN. */
    @Transactional(readOnly = true)
    public List<com.securepay.dto.AccountDtos.AccountDto> balances(Long userId) {
        return accounts.findByUserIdOrderByIdAsc(userId).stream().map(com.securepay.dto.AccountDtos.AccountDto::of).toList();
    }

    // ------------------------------------------------------------------ money requests

    @Transactional
    public RequestDto requestMoney(Long userId, RequestMoney req) {
        User me = user(userId);
        Account payerAccount = targetAccount(req.from());
        User payer = payerAccount.getUser();
        if (payer.getId().equals(userId)) throw ApiException.badRequest("You cannot request money from yourself");
        if (payerAccount.isMerchant()) throw ApiException.badRequest("Money requests can only be sent to people");
        if (blocks.existsByUserIdAndBlockedUserId(payer.getId(), userId)) {
            throw ApiException.badRequest("This person is not accepting requests from you");
        }
        if (requests.countByRequesterIdAndStatus(userId, PaymentRequest.Status.PENDING) >= MAX_PENDING_REQUESTS) {
            throw ApiException.badRequest("You have " + MAX_PENDING_REQUESTS + " requests waiting. Cancel some before sending more.");
        }
        Instant now = clock.instant();
        String note = req.note() == null || req.note().isBlank() ? null : req.note().trim();
        PaymentRequest r = requests.save(new PaymentRequest(me, payer, req.amount(), note, now, now.plus(REQUEST_TTL)));
        alerts.notify(payer, "MONEY_REQUEST", Alert.Severity.INFO,
                me.getFullName() + " (" + me.getPayId() + ") requested " + req.amount().toPlainString()
                        + (note == null ? "" : " for \"" + note + "\"") + ". Paying a request DEDUCTS money from your account; you never need to pay to receive money.", null);
        audit.log(me.getEmail(), "MONEY_REQUESTED", "request:" + r.getId(), "from user:" + payer.getId() + " amount=" + req.amount());
        return toDto(r, userId);
    }

    @Transactional
    public RequestsView requestsFor(Long userId) {
        expireOld();
        List<RequestDto> incoming = requests.findTop50ByPayerIdOrderByCreatedAtDesc(userId).stream()
                .filter(r -> !blocks.existsByUserIdAndBlockedUserId(userId, r.getRequester().getId()))
                .map(r -> toDto(r, userId)).toList();
        List<RequestDto> outgoing = requests.findTop50ByRequesterIdOrderByCreatedAtDesc(userId).stream()
                .map(r -> toDto(r, userId)).toList();
        long pending = incoming.stream().filter(r -> "PENDING".equals(r.status())).count();
        return new RequestsView(incoming, outgoing, pending);
    }

    /** The payer pays a request. The risk engine is told it is a request, which scammers abuse. */
    public TransactionResult payRequest(Long userId, String deviceId, String idemKey, Long requestId, PayRequestPayment req) {
        pins.authorize(userId, req.pin());
        // One database transaction holding the request's row lock, from checking that it is unpaid to marking it paid.
        // A second attempt with another key waits here and then finds the request closed.
        return tx.execute(s -> {
            PaymentRequest r = requests.findForUpdate(requestId).filter(x -> x.getPayer().getId().equals(userId))
                    .orElseThrow(() -> ApiException.notFound("Request not found"));
            if (r.getStatus() == PaymentRequest.Status.PAID && r.getTransactionId() != null) {
                var retried = transactions.alreadyPaidWith(userId, idemKey, r.getTransactionId());
                if (retried.isPresent()) return retried.get();
            }
            requirePending(r);
            Account to = receivingAccount(r.getRequester());
            if (to == null) throw ApiException.badRequest("The requester has no account to receive money");
            Long from = req.fromAccountId() != null ? req.fromAccountId()
                    : Optional.ofNullable(receivingAccount(user(userId))).map(Account::getId).orElse(null);
            if (from == null) throw ApiException.badRequest("Open an account first");
            String note = "Request from " + r.getRequester().getFullName() + (r.getNote() == null ? "" : ": " + r.getNote());
            TransactionResult result = transactions.transfer(userId, deviceId, idemKey,
                    new TransferRequest(from, to.getAccountNumber(), r.getAmount(), BankTransaction.Category.TRANSFER, note), null, true);
            String status = result.transaction().status();
            if (!"FAILED".equals(status) && !"DECLINED".equals(status)) {
                r.setTransactionId(result.transaction().id());
                r.close(PaymentRequest.Status.PAID, clock.instant());
                alerts.notify(r.getRequester(), "REQUEST_PAID", Alert.Severity.INFO,
                        r.getPayer().getFullName() + " paid your request of " + r.getAmount().toPlainString()
                                + ("COMPLETED".equals(status) ? "." : " (awaiting security checks)."),
                        "COMPLETED".equals(status) ? result.transaction().id() : null);
            }
            return result;
        });
    }

    @Transactional
    public RequestDto decline(Long userId, Long requestId) {
        PaymentRequest r = pendingRequestForPayer(userId, requestId);
        r.close(PaymentRequest.Status.DECLINED, clock.instant());
        alerts.notify(r.getRequester(), "REQUEST_DECLINED", Alert.Severity.INFO,
                r.getPayer().getFullName() + " declined your request of " + r.getAmount().toPlainString() + ".", null);
        return toDto(r, userId);
    }

    @Transactional
    public RequestDto cancel(Long userId, Long requestId) {
        PaymentRequest r = requests.findForUpdate(requestId).filter(x -> x.getRequester().getId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Request not found"));
        if (r.getStatus() != PaymentRequest.Status.PENDING) throw ApiException.conflict("This request is already " + r.getStatus().name().toLowerCase());
        r.close(PaymentRequest.Status.CANCELLED, clock.instant());
        return toDto(r, userId);
    }

    /** Marks pending requests past their expiry. Also called by the background job. */
    @Transactional
    public int expireOld() {
        Instant now = clock.instant();
        List<PaymentRequest> old = requests.findExpired(now);
        old.forEach(r -> r.close(PaymentRequest.Status.EXPIRED, now));
        return old.size();
    }

    private PaymentRequest pendingRequestForPayer(Long userId, Long requestId) {
        PaymentRequest r = requests.findForUpdate(requestId).filter(x -> x.getPayer().getId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Request not found"));
        requirePending(r);
        return r;
    }

    private void requirePending(PaymentRequest r) {
        if (r.getStatus() == PaymentRequest.Status.PENDING && clock.instant().isAfter(r.getExpiresAt())) {
            r.close(PaymentRequest.Status.EXPIRED, clock.instant());
        }
        if (r.getStatus() != PaymentRequest.Status.PENDING) {
            throw ApiException.conflict("This request is already " + r.getStatus().name().toLowerCase());
        }
    }

    private RequestDto toDto(PaymentRequest r, Long viewerId) {
        boolean incoming = r.getPayer().getId().equals(viewerId);
        User other = incoming ? r.getRequester() : r.getPayer();
        boolean otherIsNew = incoming && txns.countCompletedPaymentsToUser(viewerId, other.getId()) == 0;
        return new RequestDto(r.getId(), incoming ? "INCOMING" : "OUTGOING", other.getId(), other.getFullName(), other.getPayId(),
                r.getAmount(), r.getNote(), r.getStatus().name(), r.getTransactionId(), r.getCreatedAt(), r.getExpiresAt(),
                otherIsNew, reports.countByReportedUserId(other.getId()));
    }

    // ------------------------------------------------------------------ contacts

    /** People and merchants you have exchanged money with, most recent first. */
    @Transactional(readOnly = true)
    public List<Contact> contacts(Long userId) {
        Set<Long> mine = accounts.findByUserIdOrderByIdAsc(userId).stream().map(Account::getId).collect(Collectors.toSet());
        if (mine.isEmpty()) return List.of();
        Map<Long, Contact> byUser = new LinkedHashMap<>();
        Map<Long, Integer> counts = new HashMap<>();
        for (BankTransaction t : txns.findForAccounts(mine, PageRequest.of(0, 300)).getContent()) {
            if (t.getFromAccount() == null || t.getToAccount() == null) continue;
            boolean outgoing = mine.contains(t.getFromAccount().getId());
            Account other = outgoing ? t.getToAccount() : t.getFromAccount();
            if (other.getUser() == null || other.isOwnedBy(userId)) continue;
            Long otherId = other.getUser().getId();
            counts.merge(otherId, 1, Integer::sum);
            byUser.putIfAbsent(otherId, new Contact(otherId, other.getUser().getFullName(), other.getUser().getPayId(),
                    other.isMerchant(), t.getAmount(), outgoing ? "SENT" : "RECEIVED", t.getCreatedAt(), 0,
                    blocks.existsByUserIdAndBlockedUserId(userId, otherId)));
        }
        return byUser.values().stream()
                .map(c -> new Contact(c.userId(), c.name(), c.payId(), c.merchant(), c.lastAmount(), c.lastDirection(),
                        c.lastAt(), counts.get(c.userId()), c.blocked()))
                .toList();
    }

    /** Chat-style history with one person: payments both ways plus money requests. */
    @Transactional(readOnly = true)
    public ContactThread thread(Long userId, Long otherUserId) {
        if (otherUserId.equals(userId)) throw ApiException.badRequest("That is you");
        User other = user(otherUserId);
        Account target = receivingAccount(other);
        if (target == null) throw ApiException.notFound("This person has no account");
        Set<Long> mine = accounts.findByUserIdOrderByIdAsc(userId).stream().map(Account::getId).collect(Collectors.toSet());
        List<TransactionDto> payments = txns.findBetweenUsers(userId, otherUserId, PageRequest.of(0, 100)).stream()
                .map(t -> TransactionDto.of(t, mine)).toList();
        List<RequestDto> reqs = requests.findBetween(userId, otherUserId).stream().map(r -> toDto(r, userId)).toList();
        return new ContactThread(payeeView(userId, target), payments, reqs);
    }

    @Transactional
    public void block(Long userId, Long otherUserId) {
        if (otherUserId.equals(userId)) throw ApiException.badRequest("You cannot block yourself");
        user(otherUserId);
        if (!blocks.existsByUserIdAndBlockedUserId(userId, otherUserId)) {
            blocks.save(new BlockedContact(userId, otherUserId, clock.instant()));
            // Blocking also silences any pending requests from them.
            requests.findTop50ByPayerIdOrderByCreatedAtDesc(userId).stream()
                    .filter(r -> r.getStatus() == PaymentRequest.Status.PENDING && r.getRequester().getId().equals(otherUserId))
                    .forEach(r -> r.close(PaymentRequest.Status.DECLINED, clock.instant()));
            audit.log(user(userId).getEmail(), "CONTACT_BLOCKED", "user:" + otherUserId, null);
        }
    }

    @Transactional
    public void unblock(Long userId, Long otherUserId) {
        blocks.findByUserIdAndBlockedUserId(userId, otherUserId).ifPresent(blocks::delete);
    }

    /** Report a scammer: blocks them for you, raises their risk for everyone and opens a case for analysts. */
    @Transactional
    public long report(Long userId, Long otherUserId, ReportPayeeRequest req) {
        if (otherUserId.equals(userId)) throw ApiException.badRequest("You cannot report yourself");
        User me = user(userId);
        User other = user(otherUserId);
        if (reports.existsByReporterIdAndReportedUserId(userId, otherUserId)) {
            throw ApiException.conflict("You already reported this person. Our fraud team is reviewing it.");
        }
        reports.save(new PayeeReport(userId, otherUserId, req.reason(), req.details(), clock.instant()));
        block(userId, otherUserId);
        long total = reports.countByReportedUserId(otherUserId);
        fraudCases.openForPayeeReport(me, other, req.reason().name(), req.details(), total);
        alerts.notify(me, "PAYEE_REPORTED", Alert.Severity.INFO,
                "Thanks. We blocked " + other.getFullName() + " for you and our fraud team will review the report. "
                        + "Other customers will now see a warning before paying them.", null);
        audit.log(me.getEmail(), "PAYEE_REPORTED", "user:" + otherUserId, req.reason().name());
        return total;
    }

    // ------------------------------------------------------------------ helpers

    /** "to" can be a Pay ID, a 10-digit (optionally +91) phone number or an SP account number. */
    private Account targetAccount(String to) {
        String q = to == null ? "" : to.trim();
        if (q.isEmpty()) throw ApiException.badRequest("Enter a Pay ID, phone number or account number");
        Optional<Account> found;
        if (q.contains("@")) {
            found = users.findByPayIdIgnoreCase(q).map(this::receivingAccount);
        } else if (q.toUpperCase(Locale.ROOT).startsWith("SP")) {
            found = accounts.findByAccountNumber(q.toUpperCase(Locale.ROOT)).filter(a -> !a.isSystemAccount());
        } else {
            String digits = q.replaceAll("[^0-9]", "");
            if (digits.length() == 12 && digits.startsWith("91")) digits = digits.substring(2);
            String phone = digits;
            found = digits.length() == 10 ? users.findByPhoneHash(cipher.lookupHash(phone)).map(this::receivingAccount) : Optional.empty();
        }
        return found.filter(a -> a != null && a.getUser() != null)
                .orElseThrow(() -> ApiException.notFound("No SecurePay user found for \"" + q + "\". Check the Pay ID, phone number or account number."));
    }

    /** Where money sent to a person lands: their chosen primary account, else their first open account. */
    private Account receivingAccount(User u) {
        if (u.getPrimaryAccountId() != null) {
            Optional<Account> primary = accounts.findById(u.getPrimaryAccountId())
                    .filter(a -> a.getStatus() != Account.Status.CLOSED);
            if (primary.isPresent()) return primary.get();
        }
        return accounts.findByUserIdOrderByIdAsc(u.getId()).stream()
                .filter(a -> a.getStatus() != Account.Status.CLOSED).findFirst().orElse(null);
    }

    private User user(Long id) {
        return users.findById(id).orElseThrow(() -> ApiException.notFound("User not found"));
    }

    static String mask(String accountNumber) {
        return accountNumber.length() <= 4 ? accountNumber
                : accountNumber.substring(0, 2) + "••••" + accountNumber.substring(accountNumber.length() - 4);
    }
}
