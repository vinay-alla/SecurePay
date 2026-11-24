package com.securepay.service;

import com.securepay.config.SecurePayProperties;
import com.securepay.dto.AccountDtos.MoneyRequest;
import com.securepay.dto.PageDto;
import com.securepay.dto.TransactionDtos.*;
import com.securepay.exception.ApiException;
import com.securepay.fraud.FraudRuleService;
import com.securepay.fraud.FraudRuleService.Rules;
import com.securepay.fraud.RiskEngine;
import com.securepay.fraud.RiskModels.RiskContext;
import com.securepay.fraud.RiskModels.RiskResult;
import com.securepay.fraud.RiskModels.RiskSignal;
import com.securepay.ledger.LedgerService;
import com.securepay.model.*;
import com.securepay.model.BankTransaction.Category;
import com.securepay.model.BankTransaction.Status;
import com.securepay.model.BankTransaction.Type;
import com.securepay.repository.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The transaction pipeline:
 * idempotency check -> lock accounts -> mandatory checks -> risk engine -> approve / OTP / hold / decline
 * -> atomic ledger posting -> alert + audit.
 *
 * Every public method runs in one database transaction, so either everything happens or nothing does.
 */
@Service
public class TransactionService {

    private static final Duration OTP_TTL = Duration.ofMinutes(5);
    private static final int MAX_OTP_ATTEMPTS = 3;
    private static final Set<Status> COUNTS_TOWARDS_LIMIT =
            EnumSet.of(Status.COMPLETED, Status.HELD, Status.PENDING_VERIFICATION);

    private final AccountRepository accounts;
    private final BankTransactionRepository txns;
    private final UserRepository users;
    private final IdempotencyRecordRepository idempotency;
    private final RiskAssessmentRepository assessments;
    private final LedgerEntryRepository ledgerEntries;
    private final LedgerService ledger;
    private final RiskEngine riskEngine;
    private final FraudRuleService ruleService;
    private final AlertService alerts;
    private final AuditService audit;
    private final DeviceService devices;
    private final SecurePayProperties props;
    private final Clock clock;
    private final SecureRandom random;

    public TransactionService(AccountRepository accounts, BankTransactionRepository txns, UserRepository users,
                              IdempotencyRecordRepository idempotency, RiskAssessmentRepository assessments,
                              LedgerEntryRepository ledgerEntries, LedgerService ledger, RiskEngine riskEngine,
                              FraudRuleService ruleService, AlertService alerts, AuditService audit,
                              DeviceService devices, SecurePayProperties props, Clock clock, SecureRandom random) {
        this.accounts = accounts;
        this.txns = txns;
        this.users = users;
        this.idempotency = idempotency;
        this.assessments = assessments;
        this.ledgerEntries = ledgerEntries;
        this.ledger = ledger;
        this.riskEngine = riskEngine;
        this.ruleService = ruleService;
        this.alerts = alerts;
        this.audit = audit;
        this.devices = devices;
        this.props = props;
        this.clock = clock;
        this.random = random;
    }

    // ------------------------------------------------------------------ customer operations

    @Transactional
    public TransactionResult deposit(Long userId, String idemKey, Long accountId, MoneyRequest req) {
        Optional<TransactionResult> replay = replay(userId, idemKey);
        if (replay.isPresent()) return replay.get();

        User user = user(userId);
        Account account = ownedAccount(userId, accountId);
        Account cash = systemAccount();
        ledger.lock(cash, account);
        Instant now = clock.instant();

        BankTransaction t = new BankTransaction(newReference(), user, cash, account, req.amount(), Type.DEPOSIT,
                Category.OTHER, blankToDefault(req.description(), "Virtual deposit"), null, now);
        String message;
        if (account.getStatus() == Account.Status.CLOSED) {
            t.fail("Account is closed");
            txns.save(t);
            message = t.getFailureReason();
        } else {
            t.setRiskScore(0);
            t.setRiskLevel(RiskLevel.LOW);
            txns.save(t);
            ledger.post(t, cash, account, now);
            t.complete(now);
            message = "Deposit completed";
        }
        remember(userId, idemKey, t, now);
        audit.log(user.getEmail(), "DEPOSIT", t.getReference(),
                "status=" + t.getStatus() + " amount=" + t.getAmount() + " account=" + account.getAccountNumber());
        return new TransactionResult(TransactionDto.of(t, accountIdsOf(userId)), null, message, null, false);
    }

    @Transactional
    public TransactionResult withdraw(Long userId, String deviceId, String idemKey, Long accountId, MoneyRequest req) {
        Optional<TransactionResult> replay = replay(userId, idemKey);
        if (replay.isPresent()) return replay.get();

        User user = user(userId);
        Account from = ownedAccount(userId, accountId);
        return process(user, from, systemAccount(), req.amount(), Type.WITHDRAWAL, Category.OTHER,
                blankToDefault(req.description(), "Virtual withdrawal"), deviceId, idemKey);
    }

    @Transactional
    public TransactionResult transfer(Long userId, String deviceId, String idemKey, TransferRequest req) {
        Optional<TransactionResult> replay = replay(userId, idemKey);
        if (replay.isPresent()) return replay.get();

        User user = user(userId);
        Account from = ownedAccount(userId, req.fromAccountId());
        Account to = accounts.findByAccountNumber(req.toAccountNumber().trim().toUpperCase())
                .filter(a -> !a.isSystemAccount())
                .orElseThrow(() -> ApiException.notFound("Recipient account not found"));
        if (from.getId().equals(to.getId())) {
            throw ApiException.badRequest("You cannot transfer to the same account");
        }
        Category category = req.category() == null ? Category.TRANSFER : req.category();
        return process(user, from, to, req.amount(), Type.TRANSFER, category,
                blankToDefault(req.description(), "Transfer to " + to.getAccountNumber()), deviceId, idemKey);
    }

    /** Customer enters the OTP for a transaction the risk engine marked MEDIUM. */
    @Transactional
    public TransactionResult verifyOtp(Long userId, Long transactionId, String otp) {
        BankTransaction t = txns.findById(transactionId)
                .filter(x -> x.getInitiatedBy().getId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Transaction not found"));
        ledger.lock(t);
        ledger.lock(t.getFromAccount(), t.getToAccount());
        User user = t.getInitiatedBy();
        Set<Long> mine = accountIdsOf(userId);
        Instant now = clock.instant();

        if (t.getStatus() != Status.PENDING_VERIFICATION) {
            return result(t, mine, "This transaction is no longer waiting for verification (status: " + t.getStatus() + ")");
        }
        Account from = t.getFromAccount();
        if (t.getOtpExpiresAt() == null || now.isAfter(t.getOtpExpiresAt())) {
            from.releaseHold(t.getAmount());
            t.decline("Verification code expired");
            alerts.notify(user, "VERIFICATION_EXPIRED", Alert.Severity.WARNING,
                    "Transaction " + t.getReference() + " was cancelled because the verification code expired.", t.getId());
            audit.log(user.getEmail(), "OTP_EXPIRED", t.getReference(), null);
            return result(t, mine, "The code expired, so the transaction was cancelled. Your funds were released.");
        }
        if (!otpMatches(t, otp)) {
            t.setOtpAttempts(t.getOtpAttempts() + 1);
            int left = MAX_OTP_ATTEMPTS - t.getOtpAttempts();
            audit.log(user.getEmail(), "OTP_FAILED", t.getReference(), "attempt=" + t.getOtpAttempts());
            if (left <= 0) {
                from.releaseHold(t.getAmount());
                t.decline("Too many incorrect verification codes");
                alerts.notify(user, "VERIFICATION_FAILED", Alert.Severity.CRITICAL,
                        "Transaction " + t.getReference() + " was declined after " + MAX_OTP_ATTEMPTS
                                + " incorrect codes. If this was not you, freeze your account and contact support.", t.getId());
                return result(t, mine, "Too many incorrect codes. The transaction was declined.");
            }
            return result(t, mine, "Incorrect code. " + left + " attempt(s) left.");
        }

        from.releaseHold(t.getAmount());
        String failure = mandatoryCheck(from, t.getToAccount(), t.getAmount(), now, true);
        if (failure != null) {
            t.decline(failure);
            audit.log(user.getEmail(), "OTP_VERIFIED_BUT_BLOCKED", t.getReference(), failure);
            return result(t, mine, failure);
        }
        ledger.post(t, from, t.getToAccount(), now);
        t.complete(now);
        devices.trust(userId, t.getDeviceId());
        alerts.notify(user, "TRANSACTION_VERIFIED", Alert.Severity.INFO,
                "You verified and completed " + t.getReference() + ". This device is now trusted.", t.getId());
        audit.log(user.getEmail(), "OTP_VERIFIED", t.getReference(), "amount=" + t.getAmount());
        return result(t, mine, "Verified. The transaction is complete.");
    }

    @Transactional(readOnly = true)
    public PageDto<TransactionDto> history(Long userId, int page, int size) {
        Set<Long> mine = accountIdsOf(userId);
        if (mine.isEmpty()) return new PageDto<>(List.of(), page, size, 0, 0);
        return PageDto.of(txns.findForAccounts(mine, PageRequest.of(page, Math.min(size, 100))),
                t -> TransactionDto.of(t, mine));
    }

    @Transactional(readOnly = true)
    public TransactionDetail detailForCustomer(Long userId, Long transactionId) {
        Set<Long> mine = accountIdsOf(userId);
        BankTransaction t = txns.findById(transactionId)
                .filter(x -> involves(x, mine))
                .orElseThrow(() -> ApiException.notFound("Transaction not found"));
        // The recipient should not see the sender's risk assessment.
        RiskDto risk = t.getInitiatedBy().getId().equals(userId)
                ? assessments.findByTransactionId(t.getId()).map(RiskDto::of).orElse(null) : null;
        List<LedgerEntryDto> entries = ledgerEntries.findByTransactionIdOrderByIdAsc(t.getId()).stream()
                .filter(e -> mine.contains(e.getAccount().getId()))
                .map(LedgerEntryDto::of).toList();
        return new TransactionDetail(TransactionDto.of(t, mine), risk, entries);
    }

    /** CSV statement for one account between two dates (inclusive), in the bank's time zone. */
    @Transactional(readOnly = true)
    public String statementCsv(Long userId, Long accountId, LocalDate from, LocalDate to) {
        Account account = ownedAccount(userId, accountId);
        ZoneId zone = props.zone();
        Instant start = from.atStartOfDay(zone).toInstant();
        Instant end = to.plusDays(1).atStartOfDay(zone).toInstant();
        StringBuilder csv = new StringBuilder("date,reference,type,category,description,debit,credit,status\n");
        txns.findForAccountBetween(account.getId(), start, end).forEach(t -> {
            boolean debit = t.getFromAccount() != null && t.getFromAccount().getId().equals(account.getId());
            csv.append(LocalDateTime.ofInstant(t.getCreatedAt(), zone)).append(',')
                    .append(t.getReference()).append(',')
                    .append(t.getType()).append(',')
                    .append(t.getCategory()).append(',')
                    .append(csvCell(t.getDescription())).append(',')
                    .append(debit ? t.getAmount().toPlainString() : "").append(',')
                    .append(debit ? "" : t.getAmount().toPlainString()).append(',')
                    .append(t.getStatus()).append('\n');
        });
        return csv.toString();
    }

    // ------------------------------------------------------------------ admin operations

    @Transactional
    public TransactionResult review(String reviewerEmail, Long transactionId, boolean approve, String note) {
        BankTransaction t = txns.findById(transactionId).orElseThrow(() -> ApiException.notFound("Transaction not found"));
        ledger.lock(t);
        ledger.lock(t.getFromAccount(), t.getToAccount());
        if (t.getStatus() != Status.HELD) {
            throw ApiException.conflict("Only HELD transactions can be reviewed (current status: " + t.getStatus() + ")");
        }
        Instant now = clock.instant();
        Account from = t.getFromAccount();
        User customer = t.getInitiatedBy();
        from.releaseHold(t.getAmount());
        t.setReviewedBy(reviewerEmail);
        String noteText = note == null || note.isBlank() ? "" : " Note: " + note.trim();

        if (approve) {
            String failure = mandatoryCheck(from, t.getToAccount(), t.getAmount(), now, true);
            if (failure != null) {
                throw new ApiException(HttpStatus.CONFLICT, "Cannot approve: " + failure + ". Reject it instead.");
            }
            ledger.post(t, from, t.getToAccount(), now);
            t.complete(now);
            alerts.notify(customer, "TRANSACTION_APPROVED", Alert.Severity.INFO,
                    "Your held transaction " + t.getReference() + " was reviewed and approved.", t.getId());
            audit.log(reviewerEmail, "TRANSACTION_APPROVED", t.getReference(), "amount=" + t.getAmount() + noteText);
            return result(t, null, "Approved and completed");
        }
        t.decline("Rejected by fraud analyst." + noteText);
        alerts.notify(customer, "TRANSACTION_REJECTED", Alert.Severity.WARNING,
                "Your held transaction " + t.getReference() + " was rejected after review. The funds were released.", t.getId());
        audit.log(reviewerEmail, "TRANSACTION_REJECTED", t.getReference(), "amount=" + t.getAmount() + noteText);
        return result(t, null, "Rejected. Funds released back to the customer.");
    }

    @Transactional(readOnly = true)
    public PageDto<TransactionDto> adminList(Status status, RiskLevel level, int page, int size) {
        PageRequest pr = PageRequest.of(page, Math.min(size, 100));
        if (status != null) {
            return PageDto.of(txns.findByStatusOrderByCreatedAtAsc(status, pr), t -> TransactionDto.of(t, null));
        }
        if (level != null) {
            return PageDto.of(txns.findByRiskLevelOrderByCreatedAtDesc(level, pr), t -> TransactionDto.of(t, null));
        }
        return PageDto.of(txns.findAllByOrderByCreatedAtDesc(pr), t -> TransactionDto.of(t, null));
    }

    @Transactional(readOnly = true)
    public TransactionDetail adminDetail(Long transactionId) {
        BankTransaction t = txns.findById(transactionId).orElseThrow(() -> ApiException.notFound("Transaction not found"));
        return new TransactionDetail(TransactionDto.of(t, null),
                assessments.findByTransactionId(t.getId()).map(RiskDto::of).orElse(null),
                ledgerEntries.findByTransactionIdOrderByIdAsc(t.getId()).stream().map(LedgerEntryDto::of).toList());
    }

    // ------------------------------------------------------------------ pipeline

    private TransactionResult process(User user, Account from, Account to, BigDecimal amount, Type type,
                                      Category category, String description, String deviceId, String idemKey) {
        ledger.lock(from, to);
        Instant now = clock.instant();
        Set<Long> mine = accountIdsOf(user.getId());
        String device = DeviceService.normalise(deviceId);
        BankTransaction t = new BankTransaction(newReference(), user, from, to, amount, type, category,
                description, device, now);

        // 1. Mandatory checks. These can never be overridden by a low risk score.
        String failure = mandatoryCheck(from, to, amount, now, false);
        if (failure != null) {
            t.fail(failure);
            txns.save(t);
            remember(user.getId(), idemKey, t, now);
            audit.log(user.getEmail(), type + "_FAILED", t.getReference(), "amount=" + amount + " reason=" + failure);
            return result(t, mine, failure);
        }

        // 2. Risk assessment (rules + behaviour + optional ML). Runs before the new row is saved
        //    so the transaction never counts against itself.
        RiskResult risk = riskEngine.assess(new RiskContext(user, from, to, amount, type, category, device, now));
        t.setRiskScore(risk.finalScore());
        t.setRiskLevel(risk.level());
        txns.save(t);
        RiskAssessment assessment = assessments.save(new RiskAssessment(t, risk.ruleScore(), risk.mlProbability(),
                risk.modelVersion(), risk.finalScore(), risk.level(), risk.decision(), risk.reasonsText(), now));

        // 3. Act on the decision.
        String message;
        String demoOtp = null;
        String what = (type == Type.WITHDRAWAL ? "withdrawal" : "transfer") + " of " + amount.toPlainString()
                + (type == Type.TRANSFER ? " to " + to.getAccountNumber() : "");
        switch (risk.decision()) {
            case APPROVE -> {
                ledger.post(t, from, to, now);
                t.complete(now);
                message = (type == Type.WITHDRAWAL ? "Withdrawal" : "Transfer") + " completed";
            }
            case VERIFY -> {
                from.hold(amount);
                String otp = String.format("%06d", random.nextInt(1_000_000));
                t.setOtpHash(hashOtp(t.getReference(), otp));
                t.setOtpExpiresAt(now.plus(OTP_TTL));
                t.setStatus(Status.PENDING_VERIFICATION);
                if (props.demoMode()) demoOtp = otp; // stands in for SMS delivery in this simulation
                alerts.notify(user, "VERIFICATION_REQUIRED", Alert.Severity.WARNING,
                        "An unusual " + what + " needs your verification. Enter the one-time code within 5 minutes.", t.getId());
                message = "Extra verification needed. Enter the 6-digit code to complete this transaction.";
            }
            case HOLD -> {
                from.hold(amount);
                t.setStatus(Status.HELD);
                alerts.notify(user, "TRANSACTION_HELD", Alert.Severity.WARNING,
                        "Your " + what + " is on hold for a security review. The money is reserved until a decision is made.", t.getId());
                message = "Held for review by our fraud team. The funds are reserved until a decision is made.";
            }
            case DECLINE -> {
                t.decline("Declined by risk engine (score " + risk.finalScore() + ")");
                alerts.notify(user, "TRANSACTION_DECLINED", Alert.Severity.CRITICAL,
                        "We declined a " + what + " because it looked unsafe. If this was you, contact support; "
                                + "if not, freeze your account now.", t.getId());
                message = "Declined for your protection.";
            }
            default -> throw new IllegalStateException("Unknown decision " + risk.decision());
        }

        remember(user.getId(), idemKey, t, now);
        audit.log(user.getEmail(), type.name(), t.getReference(),
                "amount=" + amount + " from=" + from.getAccountNumber() + " to=" + to.getAccountNumber()
                        + " status=" + t.getStatus() + " score=" + risk.finalScore());
        if (risk.level() != RiskLevel.LOW) {
            audit.log("risk-engine", "FRAUD_ALERT", t.getReference(), "score=" + risk.finalScore() + " level="
                    + risk.level() + " signals=" + risk.signals().stream().map(RiskSignal::code).collect(Collectors.joining(",")));
        }
        return new TransactionResult(TransactionDto.of(t, mine), RiskDto.of(assessment), message, demoOtp, false);
    }

    /**
     * Hard rules. Returns a customer-facing reason, or null if the transaction may proceed.
     * @param holdAlreadyReleased true when re-checking a held/pending transaction whose hold was just released
     */
    private String mandatoryCheck(Account from, Account to, BigDecimal amount, Instant now, boolean holdAlreadyReleased) {
        if (from.getStatus() != Account.Status.ACTIVE) {
            return "Your account " + from.getAccountNumber() + " is " + from.getStatus().name().toLowerCase()
                    + " and cannot send money";
        }
        if (to.getStatus() == Account.Status.CLOSED) {
            return "The recipient account is closed";
        }
        if (from.getAvailableBalance().compareTo(amount) < 0) {
            return "Insufficient funds (available " + from.getAvailableBalance().toPlainString() + ")";
        }
        if (holdAlreadyReleased) {
            return null; // limits were already checked when the transaction was first submitted
        }
        Rules rules = ruleService.current();
        Optional<FraudRule> perTxn = rules.enabled("PER_TXN_LIMIT");
        if (perTxn.isPresent() && perTxn.get().getThreshold() != null
                && amount.compareTo(perTxn.get().getThreshold()) > 0) {
            return "Amount exceeds the per-transaction limit of " + perTxn.get().getThreshold().toPlainString();
        }
        Optional<FraudRule> daily = rules.enabled("DAILY_LIMIT");
        if (daily.isPresent() && daily.get().getThreshold() != null) {
            Instant startOfDay = LocalDate.ofInstant(now, props.zone()).atStartOfDay(props.zone()).toInstant();
            BigDecimal used = txns.sumOutgoingSince(from.getId(), startOfDay, COUNTS_TOWARDS_LIMIT);
            if (used.add(amount).compareTo(daily.get().getThreshold()) > 0) {
                return "This would exceed your daily limit of " + daily.get().getThreshold().toPlainString()
                        + " (already used " + used.toPlainString() + " today)";
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ idempotency

    private Optional<TransactionResult> replay(Long userId, String idemKey) {
        String key = validKey(idemKey);
        return idempotency.findByUserIdAndKey(userId, key).map(rec -> {
            BankTransaction t = txns.findById(rec.getTransactionId()).orElseThrow();
            RiskDto risk = assessments.findByTransactionId(t.getId()).map(RiskDto::of).orElse(null);
            return new TransactionResult(TransactionDto.of(t, accountIdsOf(userId)), risk,
                    "Duplicate request detected: returning the original result, no money was moved again.", null, true);
        });
    }

    /** Saving fails with a unique-key violation if a concurrent duplicate got there first; that rolls this one back. */
    private void remember(Long userId, String idemKey, BankTransaction t, Instant now) {
        idempotency.save(new IdempotencyRecord(validKey(idemKey), userId, t.getId(), now));
    }

    private static String validKey(String key) {
        if (key == null || key.isBlank() || key.length() > 100) {
            throw ApiException.badRequest("An Idempotency-Key header (1-100 characters) is required for money movements");
        }
        return key.trim();
    }

    // ------------------------------------------------------------------ helpers

    private TransactionResult result(BankTransaction t, Set<Long> viewerAccounts, String message) {
        RiskDto risk = assessments.findByTransactionId(t.getId()).map(RiskDto::of).orElse(null);
        return new TransactionResult(TransactionDto.of(t, viewerAccounts), risk, message, null, false);
    }

    private User user(Long userId) {
        return users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
    }

    private Account ownedAccount(Long userId, Long accountId) {
        return accounts.findById(accountId)
                .filter(a -> a.isOwnedBy(userId))
                .orElseThrow(() -> ApiException.notFound("Account not found"));
    }

    private Account systemAccount() {
        return accounts.findFirstBySystemAccountTrue()
                .orElseThrow(() -> new IllegalStateException("System cash account is missing"));
    }

    private Set<Long> accountIdsOf(Long userId) {
        return accounts.findByUserIdOrderByIdAsc(userId).stream().map(Account::getId).collect(Collectors.toSet());
    }

    private static boolean involves(BankTransaction t, Set<Long> accountIds) {
        return (t.getFromAccount() != null && accountIds.contains(t.getFromAccount().getId()))
                || (t.getToAccount() != null && accountIds.contains(t.getToAccount().getId()));
    }

    private String newReference() {
        return "TXN" + UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase();
    }

    private static String blankToDefault(String s, String fallback) {
        return s == null || s.isBlank() ? fallback : s.trim();
    }

    private static String csvCell(String s) {
        if (s == null) return "";
        String safe = s.replace("\"", "\"\"");
        // Prevent spreadsheet formula injection when the statement is opened in Excel.
        if (!safe.isEmpty() && "=+-@".indexOf(safe.charAt(0)) >= 0) safe = "'" + safe;
        return "\"" + safe + "\"";
    }

    private static String hashOtp(String reference, String otp) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((reference + ":" + otp).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean otpMatches(BankTransaction t, String otp) {
        if (t.getOtpHash() == null || otp == null) return false;
        return MessageDigest.isEqual(
                t.getOtpHash().getBytes(StandardCharsets.UTF_8),
                hashOtp(t.getReference(), otp.trim()).getBytes(StandardCharsets.UTF_8));
    }
}
