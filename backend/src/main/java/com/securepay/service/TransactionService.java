package com.securepay.service;

import com.securepay.repository.TransactionSearch;
import com.securepay.repository.PaymentRequestRepository;
import com.securepay.ledger.Money;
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
 * -> atomic ledger posting -> case, alert, budget and audit side effects.
 *
 * Every public method runs in one database transaction, so either everything happens or nothing does.
 */
@Service
public class TransactionService {

    private static final Duration OTP_TTL = Duration.ofMinutes(5);
    private static final int MAX_OTP_ATTEMPTS = 3;
    private static final int MAX_OTP_RESENDS = 3;
    private static final Set<Status> COUNTS_TOWARDS_LIMIT =
            EnumSet.of(Status.COMPLETED, Status.HELD, Status.PENDING_VERIFICATION);
    private static final Set<Type> REVERSIBLE = EnumSet.of(Type.TRANSFER, Type.BILL_PAYMENT, Type.MERCHANT_PAYMENT);

    /** Everything needed to run one outgoing payment through the pipeline. */
    private record Payment(User user, Account from, Account to, BigDecimal amount, Type type, Category category,
                           String description, String deviceId, String idemKey, Card card, Long scheduleId,
                           String merchantReference, boolean collectRequest, String requestHash) {
        Payment(User user, Account from, Account to, BigDecimal amount, Type type, Category category,
                String description, String deviceId, String idemKey, Card card, Long scheduleId, String merchantReference,
                String requestHash) {
            this(user, from, to, amount, type, category, description, deviceId, idemKey, card, scheduleId, merchantReference, false, requestHash);
        }
    }

    private final AccountRepository accounts;
    private final BankTransactionRepository txns;
    private final UserRepository users;
    private final CardRepository cards;
    private final IdempotencyRecordRepository idempotency;
    private final RiskAssessmentRepository assessments;
    private final LedgerEntryRepository ledgerEntries;
    private final LedgerService ledger;
    private final RiskEngine riskEngine;
    private final FraudRuleService ruleService;
    private final FraudCaseService fraudCases;
    private final BudgetService budgets;
    private final AlertService alerts;
    private final AuditService audit;
    private final DeviceService devices;
    private final SecurePayProperties props;
    private final Clock clock;
    private final SecureRandom random;
    private final com.securepay.config.PaymentMetrics metrics;
    private final MailService mail;
    private final PaymentRequestRepository paymentRequests;
    private final TotpService totp;

    public TransactionService(AccountRepository accounts, BankTransactionRepository txns, UserRepository users,
                              CardRepository cards, IdempotencyRecordRepository idempotency,
                              RiskAssessmentRepository assessments, LedgerEntryRepository ledgerEntries,
                              LedgerService ledger, RiskEngine riskEngine, FraudRuleService ruleService,
                              FraudCaseService fraudCases, BudgetService budgets, AlertService alerts,
                              AuditService audit, DeviceService devices, SecurePayProperties props, Clock clock,
                              SecureRandom random, com.securepay.config.PaymentMetrics metrics, MailService mail,
                              TotpService totp, PaymentRequestRepository paymentRequests) {
        this.paymentRequests = paymentRequests;
        this.mail = mail;
        this.totp = totp;
        this.accounts = accounts;
        this.txns = txns;
        this.users = users;
        this.cards = cards;
        this.idempotency = idempotency;
        this.assessments = assessments;
        this.ledgerEntries = ledgerEntries;
        this.ledger = ledger;
        this.riskEngine = riskEngine;
        this.ruleService = ruleService;
        this.fraudCases = fraudCases;
        this.budgets = budgets;
        this.alerts = alerts;
        this.audit = audit;
        this.devices = devices;
        this.props = props;
        this.clock = clock;
        this.random = random;
        this.metrics = metrics;
    }

    // ------------------------------------------------------------------ customer money movements

    @Transactional
    public TransactionResult deposit(Long userId, String idemKey, Long accountId, MoneyRequest req) {
        if (!props.virtualDeposits()) {
            throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "Free virtual deposits are off here. Add money by card instead.");
        }
        String hash = requestHash(Type.DEPOSIT, accountId, req.amount(), req.description());
        Optional<TransactionResult> replay = replay(userId, idemKey, hash);
        if (replay.isPresent()) return replay.get();

        User user = user(userId);
        Account account = ownedAccount(userId, accountId);
        Account cash = systemAccount();
        ledger.lock(cash, account);
        replay = replay(userId, idemKey, hash); // an identical request may have finished while this one waited
        if (replay.isPresent()) return replay.get();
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
        if (t.getStatus() == Status.COMPLETED) {
            alerts.notify(user, "MONEY_ADDED", Alert.Severity.INFO, "\u20B9" + t.getAmount().toPlainString()
                    + " was added to " + account.getAccountNumber() + ".", t.getId());
        }
        remember(userId, idemKey, hash, t, now);
        audit.log(user.getEmail(), "DEPOSIT", t.getReference(),
                "status=" + t.getStatus() + " amount=" + t.getAmount() + " account=" + account.getAccountNumber());
        return new TransactionResult(TransactionDto.of(t, accountIdsOf(userId)), null, message, null, false);
    }

    /**
     * Credits a card top-up that Razorpay reported as captured. The caller holds the top-up's row lock, so this runs
     * once per top-up. Returns the deposit, or null when the account was closed in the meantime (the top-up is then
     * marked for a refund by the caller).
     */
    public BankTransaction creditTopUp(Long userId, Long accountId, java.math.BigDecimal amount, String paymentId) {
        User user = user(userId);
        Account account = ownedAccount(userId, accountId);
        Account cash = systemAccount();
        ledger.lock(cash, account);
        if (account.getStatus() == Account.Status.CLOSED) return null;
        Instant now = clock.instant();
        BankTransaction t = new BankTransaction(newReference(), user, cash, account, amount, Type.DEPOSIT, Category.OTHER,
                "Card top-up (Razorpay test mode)", null, now);
        t.setMerchantReference(paymentId);
        t.setRiskScore(0);
        t.setRiskLevel(RiskLevel.LOW);
        txns.save(t);
        ledger.post(t, cash, account, now);
        t.complete(now);
        alerts.notify(user, "MONEY_ADDED", Alert.Severity.INFO, "\u20B9" + t.getAmount().toPlainString()
                + " was added to " + account.getAccountNumber() + " by card.", t.getId());
        audit.log(user.getEmail(), "TOPUP_CREDITED", t.getReference(), "payment=" + paymentId + " amount=" + t.getAmount());
        return t;
    }

    @Transactional
    public TransactionResult withdraw(Long userId, String deviceId, String idemKey, Long accountId, MoneyRequest req) {
        String hash = requestHash(Type.WITHDRAWAL, accountId, req.amount(), req.description());
        Optional<TransactionResult> replay = replay(userId, idemKey, hash);
        if (replay.isPresent()) return replay.get();
        User user = user(userId);
        Account from = ownedAccount(userId, accountId);
        return process(new Payment(user, from, systemAccount(), req.amount(), Type.WITHDRAWAL, Category.OTHER,
                blankToDefault(req.description(), "Virtual withdrawal"), deviceId, idemKey, null, null, null, hash));
    }

    @Transactional
    public TransactionResult transfer(Long userId, String deviceId, String idemKey, TransferRequest req) {
        return transfer(userId, deviceId, idemKey, req, null);
    }

    /** Also used by the scheduler, which passes the schedule id so the transaction links back to it. */
    @Transactional
    public TransactionResult transfer(Long userId, String deviceId, String idemKey, TransferRequest req, Long scheduleId) {
        return transfer(userId, deviceId, idemKey, req, scheduleId, false);
    }

    /** collectRequest = true when the payer is paying someone else's money request. */
    @Transactional
    public TransactionResult transfer(Long userId, String deviceId, String idemKey, TransferRequest req, Long scheduleId,
                                      boolean collectRequest) {
        String hash = requestHash(Type.TRANSFER, req.fromAccountId(), req.toAccountNumber().trim().toUpperCase(), req.amount(), req.category(), req.description());
        Optional<TransactionResult> replay = replay(userId, idemKey, hash);
        if (replay.isPresent()) return replay.get();

        User user = user(userId);
        Account from = ownedAccount(userId, req.fromAccountId());
        Account to = recipient(req.toAccountNumber());
        if (from.getId().equals(to.getId())) {
            throw ApiException.badRequest("You cannot transfer to the same account");
        }
        Category category = req.category() == null ? Category.TRANSFER : req.category();
        return process(new Payment(user, from, to, req.amount(), Type.TRANSFER, category,
                blankToDefault(req.description(), "Transfer to " + to.getAccountNumber()), deviceId, idemKey,
                null, scheduleId, null, collectRequest, hash));
    }

    @Transactional
    public TransactionResult payBill(Long userId, String deviceId, String idemKey, BillPaymentRequest req) {
        String hash = requestHash(Type.BILL_PAYMENT, req.fromAccountId(), req.billerAccountNumber(), req.consumerNumber(), req.amount());
        Optional<TransactionResult> replay = replay(userId, idemKey, hash);
        if (replay.isPresent()) return replay.get();

        User user = user(userId);
        Account from = ownedAccount(userId, req.fromAccountId());
        Account biller = recipient(req.billerAccountNumber());
        if (!"UTILITIES".equals(biller.getMerchantCategory())) {
            throw ApiException.badRequest("That account is not a registered biller");
        }
        String consumer = req.consumerNumber().trim().toUpperCase();
        return process(new Payment(user, from, biller, req.amount(), Type.BILL_PAYMENT, Category.UTILITIES,
                biller.getUser().getFullName() + " bill " + consumer, deviceId, idemKey, null, null, consumer, hash));
    }

    @Transactional
    public TransactionResult payMerchant(Long userId, String deviceId, String idemKey, MerchantPaymentRequest req) {
        String hash = requestHash(Type.MERCHANT_PAYMENT, req.merchantAccountNumber(), req.fromAccountId(), req.cardId(), req.amount(), req.description());
        Optional<TransactionResult> replay = replay(userId, idemKey, hash);
        if (replay.isPresent()) return replay.get();

        User user = user(userId);
        Account merchant = recipient(req.merchantAccountNumber());
        if (!merchant.isMerchant()) throw ApiException.badRequest("That account is not a registered merchant");

        Card card = null;
        Account from;
        if (req.cardId() != null) {
            card = cards.findById(req.cardId()).filter(c -> c.getUser().getId().equals(userId))
                    .orElseThrow(() -> ApiException.notFound("Card not found"));
            from = card.getAccount();
        } else if (req.fromAccountId() != null) {
            from = ownedAccount(userId, req.fromAccountId());
        } else {
            throw ApiException.badRequest("Choose an account or a card to pay with");
        }
        if (from.getId().equals(merchant.getId())) throw ApiException.badRequest("You cannot pay your own account");
        Category category = categoryOf(merchant);
        String description = blankToDefault(req.description(), "Payment to " + merchant.getUser().getFullName())
                + (card == null ? "" : " (card ••" + card.getLast4() + ")");
        return process(new Payment(user, from, merchant, req.amount(), Type.MERCHANT_PAYMENT, category, description,
                deviceId, idemKey, card, null, null, hash));
    }

    /** Customer enters the OTP for a transaction the risk engine marked MEDIUM. */
    @Transactional
    public TransactionResult verifyOtp(Long userId, Long transactionId, String otp) {
        BankTransaction t = initiatedBy(userId, transactionId);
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
            expire(t);
            return result(t, mine, "The code expired, so the transaction was cancelled. Your funds were released.");
        }
        // A customer with an authenticator app can use its current code instead of the emailed one.
        boolean ok = otpMatches(t, otp)
                || (otp != null && otp.trim().matches("\\d{6}") && totp.verify(user, otp.trim()));
        if (!ok) {
            t.setOtpAttempts(t.getOtpAttempts() + 1);
            int left = MAX_OTP_ATTEMPTS - t.getOtpAttempts();
            audit.log(user.getEmail(), "OTP_FAILED", t.getReference(), "attempt=" + t.getOtpAttempts());
            if (left <= 0) {
                from.releaseHold(t.getAmount());
                t.decline("Too many incorrect verification codes");
                reopenRequest(t, now);
                alerts.notify(user, "VERIFICATION_FAILED", Alert.Severity.CRITICAL,
                        "Transaction " + t.getReference() + " was declined after " + MAX_OTP_ATTEMPTS
                                + " incorrect codes. If this was not you, freeze your account and contact support.", t.getId());
                return result(t, mine, "Too many incorrect codes. The transaction was declined.");
            }
            return result(t, mine, "Incorrect code. " + left + " attempt(s) left.");
        }

        from.releaseHold(t.getAmount());
        String failure = mandatoryCheck(from, t.getToAccount(), t.getAmount(), now, true, null);
        if (failure != null) {
            t.decline(failure);
            reopenRequest(t, now);
            audit.log(user.getEmail(), "OTP_VERIFIED_BUT_BLOCKED", t.getReference(), failure);
            return result(t, mine, failure);
        }
        ledger.post(t, from, t.getToAccount(), now);
        t.complete(now);
        onCompleted(t);
        devices.trust(userId, t.getDeviceId());
        alerts.notify(user, "TRANSACTION_VERIFIED", Alert.Severity.INFO,
                "You verified and completed " + t.getReference() + ". This device is now trusted.", t.getId());
        audit.log(user.getEmail(), "OTP_VERIFIED", t.getReference(), "amount=" + t.getAmount());
        return result(t, mine, "Verified. The transaction is complete.");
    }

    /** Sends a fresh code (new 5-minute window, attempts reset) for a transaction still awaiting verification. */
    @Transactional
    public TransactionResult resendOtp(Long userId, Long transactionId) {
        BankTransaction t = initiatedBy(userId, transactionId);
        ledger.lock(t);
        Set<Long> mine = accountIdsOf(userId);
        if (t.getStatus() != Status.PENDING_VERIFICATION) {
            return result(t, mine, "This transaction is no longer waiting for verification");
        }
        // Wrong guesses carry over to the new code; otherwise asking for codes would buy unlimited guesses.
        if (t.getOtpResends() >= MAX_OTP_RESENDS) {
            throw ApiException.badRequest("You have asked for the most codes allowed for one payment. Use the latest code, "
                    + "or let this payment expire and start again.");
        }
        t.setOtpResends(t.getOtpResends() + 1);
        String otp = String.format("%06d", random.nextInt(1_000_000));
        t.setOtpHash(hashOtp(t.getReference(), otp));
        t.setOtpExpiresAt(clock.instant().plus(OTP_TTL));
        audit.log(t.getInitiatedBy().getEmail(), "OTP_RESENT", t.getReference(), null);
        RiskDto risk = assessments.findByTransactionId(t.getId()).map(RiskDto::of).orElse(null);
        String shown = mail.deliverCode(t.getInitiatedBy(), "approve payment " + t.getReference(), otp, OTP_TTL);
        return new TransactionResult(TransactionDto.of(t, mine), risk,
                (shown == null ? "A new code was emailed to you." : "A new code was issued.") + " It is valid for 5 minutes.",
                shown, false);
    }

    /** Releases the hold on a PENDING_VERIFICATION transaction whose code expired. Used by the background job. */
    @Transactional
    public boolean expirePending(Long transactionId) {
        BankTransaction t = txns.findById(transactionId).orElse(null);
        if (t == null) return false;
        ledger.lock(t);
        ledger.lock(t.getFromAccount());
        if (t.getStatus() != Status.PENDING_VERIFICATION || t.getOtpExpiresAt() == null
                || !clock.instant().isAfter(t.getOtpExpiresAt())) {
            return false;
        }
        expire(t);
        return true;
    }

    public List<Long> expiredPendingIds() {
        return txns.findExpiredPendingIds(clock.instant());
    }

    /** A money request was marked paid while its payment waited for checks. If that payment then fails, it is owed again. */
    private void reopenRequest(BankTransaction t, Instant now) {
        paymentRequests.findByTransactionId(t.getId()).ifPresent(r -> {
            r.reopen(now);
            alerts.notify(r.getRequester(), "REQUEST_NOT_PAID", Alert.Severity.WARNING, r.getPayer().getFullName()
                    + "'s payment of \u20B9" + r.getAmount().toPlainString() + " for your request did not go through.", null);
        });
    }

    private void expire(BankTransaction t) {
        t.getFromAccount().releaseHold(t.getAmount());
        t.decline("Verification code expired");
        reopenRequest(t, clock.instant());
        alerts.notify(t.getInitiatedBy(), "VERIFICATION_EXPIRED", Alert.Severity.WARNING,
                "Transaction " + t.getReference() + " was cancelled because it was not verified in time. Your funds were released.", t.getId());
        audit.log(t.getInitiatedBy().getEmail(), "OTP_EXPIRED", t.getReference(), null);
    }

    // ------------------------------------------------------------------ customer queries

    private static final org.springframework.data.domain.Sort NEWEST_FIRST =
            org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Order.desc("createdAt"),
                    org.springframework.data.domain.Sort.Order.desc("id"));

    @Transactional(readOnly = true)
    public PageDto<TransactionDto> history(Long userId, TransactionSearch search, int page, int size) {
        Set<Long> mine = accountIdsOf(userId);
        if (mine.isEmpty()) return new PageDto<>(List.of(), page, size, 0, 0);
        return PageDto.of(txns.findAll(search.forCustomer(mine, props.zone()), PageDto.request(page, size, 100, NEWEST_FIRST)),
                t -> TransactionDto.forCustomer(t, mine));
    }

    @Transactional(readOnly = true)
    public TransactionDetail detailForCustomer(Long userId, Long transactionId) {
        Set<Long> mine = accountIdsOf(userId);
        BankTransaction t = txns.findById(transactionId)
                .filter(x -> visibleTo(x, mine))
                .orElseThrow(() -> ApiException.notFound("Transaction not found"));
        // The recipient should not see the sender's risk assessment.
        RiskDto risk = t.getInitiatedBy().getId().equals(userId)
                ? assessments.findByTransactionId(t.getId()).map(RiskDto::of).orElse(null) : null;
        List<LedgerEntryDto> entries = ledgerEntries.findByTransactionIdOrderByIdAsc(t.getId()).stream()
                .filter(e -> mine.contains(e.getAccount().getId()))
                .map(LedgerEntryDto::of).toList();
        return new TransactionDetail(TransactionDto.forCustomer(t, mine), risk, entries);
    }

    /** Used by support to check that a disputed transaction belongs to the customer. */
    @Transactional(readOnly = true)
    public BankTransaction involvingCustomer(Long userId, Long transactionId) {
        Set<Long> mine = accountIdsOf(userId);
        return txns.findById(transactionId).filter(x -> visibleTo(x, mine))
                .orElseThrow(() -> ApiException.notFound("Transaction not found"));
    }

    /** CSV statement for one account between two dates (inclusive), in the bank's time zone. */
    @Transactional(readOnly = true)
    public String statementCsv(Long userId, Long accountId, LocalDate from, LocalDate to) {
        Account account = ownedAccount(userId, accountId);
        ZoneId zone = props.zone();
        StringBuilder csv = new StringBuilder("date,reference,type,category,description,debit,credit,status\n");
        txns.findForAccountBetween(account.getId(), from.atStartOfDay(zone).toInstant(),
                to.plusDays(1).atStartOfDay(zone).toInstant()).forEach(t -> {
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
        refuseOwnPayment(reviewerEmail, t);
        from.releaseHold(t.getAmount());
        t.setReviewedBy(reviewerEmail);
        String noteText = note == null || note.isBlank() ? "" : " Note: " + note.trim();

        if (approve) {
            String failure = mandatoryCheck(from, t.getToAccount(), t.getAmount(), now, true, null);
            if (failure != null) {
                throw new ApiException(HttpStatus.CONFLICT, "Cannot approve: " + failure + ". Reject it instead.");
            }
            ledger.post(t, from, t.getToAccount(), now);
            t.complete(now);
            onCompleted(t);
            fraudCases.onHeldTransactionReviewed(t, true, reviewerEmail, note);
            alerts.notify(customer, "TRANSACTION_APPROVED", Alert.Severity.INFO,
                    "Your held transaction " + t.getReference() + " was reviewed and approved.", t.getId());
            audit.log(reviewerEmail, "TRANSACTION_APPROVED", t.getReference(), "amount=" + t.getAmount() + noteText);
            return result(t, null, "Approved and completed");
        }
        t.decline("Rejected by fraud analyst." + noteText);
        reopenRequest(t, now);
        fraudCases.onHeldTransactionReviewed(t, false, reviewerEmail, note);
        alerts.notify(customer, "TRANSACTION_REJECTED", Alert.Severity.WARNING,
                "Your held transaction " + t.getReference() + " was rejected after review. The funds were released.", t.getId());
        audit.log(reviewerEmail, "TRANSACTION_REJECTED", t.getReference(), "amount=" + t.getAmount() + noteText);
        return result(t, null, "Rejected. Funds released back to the customer.");
    }

    /** Separation of duties: nobody decides on a payment they sent or would receive. */
    private static void refuseOwnPayment(String staffEmail, BankTransaction t) {
        User payee = t.getToAccount() == null ? null : t.getToAccount().getUser();
        if (staffEmail.equalsIgnoreCase(t.getInitiatedBy().getEmail())
                || (payee != null && staffEmail.equalsIgnoreCase(payee.getEmail()))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "You can't decide on your own payment. Another analyst must do it.");
        }
    }

    /**
     * Refunds a completed payment with a new REVERSAL transaction (the original is never edited, only marked
     * REVERSED), so the ledger keeps a full history. Fails if the recipient no longer has the money.
     */
    @Transactional
    public TransactionResult reverse(String adminEmail, Long transactionId, String reason) {
        BankTransaction original = txns.findById(transactionId).orElseThrow(() -> ApiException.notFound("Transaction not found"));
        ledger.lock(original);
        Account payer = original.getFromAccount();
        Account payee = original.getToAccount();
        ledger.lock(payer, payee);
        if (original.getStatus() != Status.COMPLETED || !REVERSIBLE.contains(original.getType())) {
            throw ApiException.conflict("Only completed transfers and payments can be reversed");
        }
        refuseOwnPayment(adminEmail, original);
        if (payee.getAvailableBalance().compareTo(original.getAmount()) < 0) {
            throw ApiException.conflict("The recipient's available balance (" + payee.getAvailableBalance().toPlainString()
                    + ") is lower than the amount. Freeze the recipient and recover the funds manually.");
        }
        Instant now = clock.instant();
        BankTransaction reversal = new BankTransaction(newReference(), original.getInitiatedBy(), payee, payer,
                original.getAmount(), Type.REVERSAL, original.getCategory(),
                "Reversal of " + original.getReference(), null, now);
        reversal.setReversalOf(original.getId());
        reversal.setReviewedBy(adminEmail);
        reversal.setRiskScore(0);
        reversal.setRiskLevel(RiskLevel.LOW);
        txns.save(reversal);
        ledger.post(reversal, payee, payer, now);
        reversal.complete(now);
        original.setStatus(Status.REVERSED);

        alerts.notify(original.getInitiatedBy(), "TRANSACTION_REVERSED", Alert.Severity.INFO,
                "Transaction " + original.getReference() + " was reversed and " + original.getAmount().toPlainString()
                        + " returned to " + payer.getAccountNumber() + ".", reversal.getId());
        if (payee.getUser() != null && !payee.getUser().getId().equals(original.getInitiatedBy().getId())) {
            alerts.notify(payee.getUser(), "TRANSACTION_REVERSED", Alert.Severity.WARNING,
                    "A payment of " + original.getAmount().toPlainString() + " you received (" + original.getReference()
                            + ") was reversed by SecurePay. Reason: " + reason, reversal.getId());
        }
        audit.log(adminEmail, "TRANSACTION_REVERSED", original.getReference(),
                "reversal=" + reversal.getReference() + " amount=" + original.getAmount() + " reason: " + reason);
        return result(reversal, null, "Reversed. " + original.getAmount().toPlainString() + " returned to the payer.");
    }

    @Transactional(readOnly = true)
    /** Status and risk combine. The review queue (HELD) lists the oldest first, so nothing waits forever. */
    public PageDto<TransactionDto> adminList(TransactionSearch search, int page, int size) {
        org.springframework.data.domain.Sort order = search.status() == Status.HELD
                ? org.springframework.data.domain.Sort.by("createdAt", "id") : NEWEST_FIRST;
        return PageDto.of(txns.findAll(search.forAdmin(props.zone()), PageDto.request(page, size, 100, order)),
                t -> TransactionDto.of(t, null));
    }

    @Transactional(readOnly = true)
    public TransactionDetail adminDetail(Long transactionId) {
        BankTransaction t = txns.findById(transactionId).orElseThrow(() -> ApiException.notFound("Transaction not found"));
        return new TransactionDetail(TransactionDto.of(t, null),
                assessments.findByTransactionId(t.getId()).map(RiskDto::of).orElse(null),
                ledgerEntries.findByTransactionIdOrderByIdAsc(t.getId()).stream().map(LedgerEntryDto::of).toList());
    }

    /** Administrative report of every transaction in a date range. */
    @Transactional(readOnly = true)
    public String reportCsv(LocalDate from, LocalDate to) {
        ZoneId zone = props.zone();
        StringBuilder csv = new StringBuilder(
                "date,reference,type,category,status,amount,from_account,to_account,initiated_by,risk_score,risk_level,failure_reason\n");
        for (BankTransaction t : txns.findAllBetween(from.atStartOfDay(zone).toInstant(),
                to.plusDays(1).atStartOfDay(zone).toInstant())) {
            csv.append(LocalDateTime.ofInstant(t.getCreatedAt(), zone)).append(',')
                    .append(t.getReference()).append(',').append(t.getType()).append(',').append(t.getCategory()).append(',')
                    .append(t.getStatus()).append(',').append(t.getAmount().toPlainString()).append(',')
                    .append(t.getFromAccount() == null ? "" : t.getFromAccount().getAccountNumber()).append(',')
                    .append(t.getToAccount() == null ? "" : t.getToAccount().getAccountNumber()).append(',')
                    .append(csvCell(t.getInitiatedBy().getEmail())).append(',')
                    .append(t.getRiskScore() == null ? "" : t.getRiskScore()).append(',')
                    .append(t.getRiskLevel() == null ? "" : t.getRiskLevel()).append(',')
                    .append(csvCell(t.getFailureReason())).append('\n');
        }
        return csv.toString();
    }

    // ------------------------------------------------------------------ pipeline

    private TransactionResult process(Payment p) {
        long start = System.nanoTime();
        TransactionResult result = null;
        try {
            result = processLocked(p);
            return result;
        } finally {
            metrics.recordPayment(p.type().name(), result == null ? "ERROR" : result.transaction().status(),
                    System.nanoTime() - start);
        }
    }

    private TransactionResult processLocked(Payment p) {
        ledger.lock(p.from(), p.to());
        // A duplicate sent at the same moment waits for the lock above; by now the first one has committed its result.
        Optional<TransactionResult> replay = replay(p.user().getId(), p.idemKey(), p.requestHash());
        if (replay.isPresent()) return replay.get();
        Instant now = clock.instant();
        Set<Long> mine = accountIdsOf(p.user().getId());
        String device = DeviceService.normalise(p.deviceId());
        BankTransaction t = new BankTransaction(newReference(), p.user(), p.from(), p.to(), p.amount(), p.type(),
                p.category(), p.description(), device, now);
        t.setCardId(p.card() == null ? null : p.card().getId());
        t.setScheduledPaymentId(p.scheduleId());
        t.setMerchantReference(p.merchantReference());

        // 1. Mandatory checks. These can never be overridden by a low risk score.
        String failure = mandatoryCheck(p.from(), p.to(), p.amount(), now, false, p.card());
        if (failure != null) {
            t.fail(failure);
            txns.save(t);
            remember(p.user().getId(), p.idemKey(), p.requestHash(), t, now);
            audit.log(p.user().getEmail(), p.type() + "_FAILED", t.getReference(), "amount=" + p.amount() + " reason=" + failure);
            return result(t, mine, failure);
        }

        // 2. Risk assessment (rules + behaviour + optional ML). Runs before the new row is saved
        //    so the transaction never counts against itself.
        long riskStart = System.nanoTime();
        RiskResult risk = riskEngine.assess(new RiskContext(p.user(), p.from(), p.to(), p.amount(), p.type(),
                p.category(), device, now, mine, p.card(), p.collectRequest()));
        metrics.recordRiskAssessment(System.nanoTime() - riskStart);
        metrics.recordDecision(risk.finalScore(), risk.decision());
        t.setRiskScore(risk.finalScore());
        t.setRiskLevel(risk.level());
        txns.save(t);
        RiskAssessment assessment = assessments.save(new RiskAssessment(t, risk.ruleScore(), risk.mlProbability(),
                risk.modelVersion(), risk.finalScore(), risk.level(), risk.decision(), risk.reasonsText(), now));

        // 3. Act on the decision.
        String message;
        String demoOtp = null;
        String what = label(p.type()) + " of " + p.amount().toPlainString()
                + (p.type() == Type.WITHDRAWAL ? "" : " to " + p.to().getAccountNumber());
        switch (risk.decision()) {
            case APPROVE -> {
                ledger.post(t, p.from(), p.to(), now);
                t.complete(now);
                onCompleted(t);
                alerts.notify(p.user(), "PAYMENT_SENT", Alert.Severity.INFO, capitalise(label(p.type())) + " of \u20B9"
                        + p.amount().toPlainString() + (p.type() == Type.WITHDRAWAL ? "" : " to " + ownerName(p.to()))
                        + " completed.", t.getId());
                message = capitalise(label(p.type())) + " completed";
            }
            case VERIFY -> {
                p.from().hold(p.amount());
                String otp = String.format("%06d", random.nextInt(1_000_000));
                t.setOtpHash(hashOtp(t.getReference(), otp));
                t.setOtpExpiresAt(now.plus(OTP_TTL));
                t.setStatus(Status.PENDING_VERIFICATION);
                // Emailed when mail is configured; otherwise returned and shown on screen (demo mode).
                demoOtp = mail.deliverCode(p.user(), "approve payment " + t.getReference(), otp, OTP_TTL);
                alerts.notify(p.user(), "VERIFICATION_REQUIRED", Alert.Severity.WARNING,
                        "An unusual " + what + " needs your verification. Enter the one-time code within 5 minutes.", t.getId());
                String where = (demoOtp == null ? " we emailed you" : "")
                        + (p.user().isTotpEnabled() ? " (or one from your authenticator app)" : "");
                message = "Extra verification needed. Enter the 6-digit code" + where + " to complete this transaction.";
            }
            case HOLD -> {
                p.from().hold(p.amount());
                t.setStatus(Status.HELD);
                fraudCases.openForRiskDecision(t, risk);
                alerts.notify(p.user(), "TRANSACTION_HELD", Alert.Severity.WARNING,
                        "Your " + what + " is on hold for a security review. The money is reserved until a decision is made.", t.getId());
                message = "Held for review by our fraud team. The funds are reserved until a decision is made.";
            }
            case DECLINE -> {
                t.decline("Declined by risk engine (score " + risk.finalScore() + ")");
                fraudCases.openForRiskDecision(t, risk);
                alerts.notify(p.user(), "TRANSACTION_DECLINED", Alert.Severity.CRITICAL,
                        "We declined a " + what + " because it looked unsafe. If this was you, contact support; "
                                + "if not, freeze your account now.", t.getId());
                message = "Declined for your protection.";
            }
            default -> throw new IllegalStateException("Unknown decision " + risk.decision());
        }

        remember(p.user().getId(), p.idemKey(), p.requestHash(), t, now);
        audit.log(p.user().getEmail(), p.type().name(), t.getReference(),
                "amount=" + p.amount() + " from=" + p.from().getAccountNumber() + " to=" + p.to().getAccountNumber()
                        + " status=" + t.getStatus() + " score=" + risk.finalScore());
        if (risk.level() != RiskLevel.LOW) {
            audit.log("risk-engine", "FRAUD_ALERT", t.getReference(), "score=" + risk.finalScore() + " level="
                    + risk.level() + " signals=" + risk.signals().stream().map(RiskSignal::code).collect(Collectors.joining(",")));
        }
        return new TransactionResult(TransactionDto.of(t, mine), RiskDto.of(assessment), message, demoOtp, false);
    }

    /** Side effects of money actually leaving a customer account. */
    private void onCompleted(BankTransaction t) {
        if (RiskEngine.isOutgoing(t.getType())) budgets.afterSpend(t);
        User payee = t.getToAccount() == null ? null : t.getToAccount().getUser();
        if (t.getType() == Type.TRANSFER && payee != null && !payee.getId().equals(t.getInitiatedBy().getId())) {
            alerts.notify(payee, "MONEY_RECEIVED", Alert.Severity.INFO, "You received \u20B9" + t.getAmount().toPlainString()
                    + " from " + t.getInitiatedBy().getFullName() + ".", t.getId());
        }
    }

    /**
     * Hard rules. Returns a customer-facing reason, or null if the transaction may proceed.
     * @param holdAlreadyReleased true when re-checking a held/pending transaction whose hold was just released
     */
    private String mandatoryCheck(Account from, Account to, BigDecimal amount, Instant now, boolean holdAlreadyReleased,
                                  Card card) {
        if (from.getStatus() != Account.Status.ACTIVE) {
            return "Your account " + from.getAccountNumber() + " is " + from.getStatus().name().toLowerCase()
                    + " and cannot send money";
        }
        if (to.getStatus() == Account.Status.CLOSED) {
            return "The recipient account is closed";
        }
        if (card != null) {
            if (card.getStatus() != Card.Status.ACTIVE) return "Card ending " + card.getLast4() + " is " + card.getStatus().name().toLowerCase();
            if (!card.isOnlineEnabled()) return "Online payments are turned off for card ending " + card.getLast4();
            YearMonth expiry = YearMonth.of(card.getExpiryYear(), card.getExpiryMonth());
            if (YearMonth.now(clock.withZone(props.zone())).isAfter(expiry)) return "Card ending " + card.getLast4() + " has expired";
            if (amount.compareTo(card.getPerTxnLimit()) > 0) {
                return "Amount exceeds the card limit of " + card.getPerTxnLimit().toPlainString();
            }
        }
        if (from.getAvailableBalance().compareTo(amount) < 0) {
            return "Insufficient funds (available " + from.getAvailableBalance().toPlainString() + ")";
        }
        if (holdAlreadyReleased) {
            return null; // limits were already checked when the transaction was first submitted
        }
        Rules rules = ruleService.current();
        BigDecimal perTxn = min(rules.enabled("PER_TXN_LIMIT").map(FraudRule::getThreshold).orElse(null), from.getPerTxnLimit());
        if (perTxn != null && amount.compareTo(perTxn) > 0) {
            return "Amount exceeds the per-transaction limit of " + perTxn.toPlainString();
        }
        ZoneId zone = props.zone();
        BigDecimal daily = min(rules.enabled("DAILY_LIMIT").map(FraudRule::getThreshold).orElse(null), from.getDailyLimit());
        if (daily != null) {
            Instant startOfDay = LocalDate.ofInstant(now, zone).atStartOfDay(zone).toInstant();
            BigDecimal used = Money.toRupees(txns.sumOutgoingPaiseSince(from.getId(), startOfDay, COUNTS_TOWARDS_LIMIT));
            if (used.add(amount).compareTo(daily) > 0) {
                return "This would exceed the daily limit of " + daily.toPlainString()
                        + " (already used " + used.toPlainString() + " today)";
            }
        }
        BigDecimal monthly = min(rules.enabled("MONTHLY_LIMIT").map(FraudRule::getThreshold).orElse(null), from.getMonthlyLimit());
        if (monthly != null) {
            Instant startOfMonth = LocalDate.ofInstant(now, zone).withDayOfMonth(1).atStartOfDay(zone).toInstant();
            BigDecimal used = Money.toRupees(txns.sumOutgoingPaiseSince(from.getId(), startOfMonth, COUNTS_TOWARDS_LIMIT));
            if (used.add(amount).compareTo(monthly) > 0) {
                return "This would exceed the monthly limit of " + monthly.toPlainString()
                        + " (already used " + used.toPlainString() + " this month)";
            }
        }
        return null;
    }

    private static BigDecimal min(BigDecimal bank, BigDecimal customer) {
        if (bank == null) return customer;
        if (customer == null) return bank;
        return bank.min(customer);
    }

    // ------------------------------------------------------------------ idempotency

    /**
     * The result of an earlier request with the same key, if there was one.
     * The key must be reused only for the same payment: a different amount or recipient is refused.
     */
    private Optional<TransactionResult> replay(Long userId, String idemKey, String requestHash) {
        String key = validKey(idemKey);
        return idempotency.findByUserIdAndKey(userId, key).map(rec -> {
            if (rec.getRequestHash() != null && !rec.getRequestHash().equals(requestHash)) {
                throw ApiException.conflict("This Idempotency-Key was already used for a different payment. Use a new key.");
            }
            BankTransaction t = txns.findById(rec.getTransactionId()).orElseThrow();
            RiskDto risk = assessments.findByTransactionId(t.getId()).map(RiskDto::of).orElse(null);
            return new TransactionResult(TransactionDto.of(t, accountIdsOf(userId)), risk,
                    "Duplicate request detected: returning the original result, no money was moved again.", null, true);
        });
    }

    /** Saving fails with a unique-key violation if a concurrent duplicate got there first; that rolls this one back. */
    private void remember(Long userId, String idemKey, String requestHash, BankTransaction t, Instant now) {
        idempotency.save(new IdempotencyRecord(validKey(idemKey), userId, t.getId(), requestHash, now));
    }

    private static String requestHash(Type type, Object... parts) {
        StringBuilder sb = new StringBuilder(type.name());
        for (Object p : parts) {
            String text = p == null ? "" : p instanceof BigDecimal amount ? Long.toString(Money.toPaise(amount)) : p.toString().trim();
            sb.append('|').append(text.length()).append(':').append(text);
        }
        return sha256(sb.toString());
    }

    /** True when this key already paid with exactly this transaction (used to answer a retried money-request payment). */
    @Transactional(readOnly = true)
    public Optional<TransactionResult> alreadyPaidWith(Long userId, String idemKey, Long transactionId) {
        return idempotency.findByUserIdAndKey(userId, validKey(idemKey))
                .filter(r -> r.getTransactionId().equals(transactionId))
                .flatMap(r -> replay(userId, idemKey, r.getRequestHash()));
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
        if (accountId == null) throw ApiException.badRequest("Choose an account");
        return accounts.findById(accountId)
                .filter(a -> a.isOwnedBy(userId))
                .orElseThrow(() -> ApiException.notFound("Account not found"));
    }

    private Account recipient(String accountNumber) {
        return accounts.findByAccountNumber(accountNumber.trim().toUpperCase())
                .filter(a -> !a.isSystemAccount())
                .orElseThrow(() -> ApiException.notFound("Recipient account not found"));
    }

    private BankTransaction initiatedBy(Long userId, Long transactionId) {
        return txns.findById(transactionId)
                .filter(x -> x.getInitiatedBy().getId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Transaction not found"));
    }

    private Account systemAccount() {
        return accounts.findFirstBySystemAccountTrue()
                .orElseThrow(() -> new IllegalStateException("System cash account is missing"));
    }

    private Set<Long> accountIdsOf(Long userId) {
        return accounts.findByUserIdOrderByIdAsc(userId).stream().map(Account::getId).collect(Collectors.toSet());
    }

    /** Same rule as TransactionSearch.forCustomer: what they sent, and what they received once it arrived. */
    private static boolean visibleTo(BankTransaction t, Set<Long> accountIds) {
        if (t.getFromAccount() != null && accountIds.contains(t.getFromAccount().getId())) return true;
        return t.getToAccount() != null && accountIds.contains(t.getToAccount().getId())
                && TransactionSearch.VISIBLE_TO_RECIPIENT.contains(t.getStatus());
    }

    private static boolean involves(BankTransaction t, Set<Long> accountIds) {
        return (t.getFromAccount() != null && accountIds.contains(t.getFromAccount().getId()))
                || (t.getToAccount() != null && accountIds.contains(t.getToAccount().getId()));
    }

    private static Category categoryOf(Account merchant) {
        try {
            return Category.valueOf(merchant.getMerchantCategory());
        } catch (IllegalArgumentException | NullPointerException e) {
            return Category.SHOPPING;
        }
    }

    private static String label(Type type) {
        return switch (type) {
            case TRANSFER -> "transfer";
            case WITHDRAWAL -> "withdrawal";
            case BILL_PAYMENT -> "bill payment";
            case MERCHANT_PAYMENT -> "payment";
            case DEPOSIT -> "deposit";
            case REVERSAL -> "reversal";
        };
    }

    private static String capitalise(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private String newReference() {
        return "TXN" + UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase();
    }

    private static String blankToDefault(String s, String fallback) {
        return s == null || s.isBlank() ? fallback : s.trim();
    }

    static String csvCell(String s) {
        if (s == null) return "";
        String safe = s.replace("\"", "\"\"");
        // Prevent spreadsheet formula injection when the file is opened in Excel.
        if (!safe.isEmpty() && "=+-@".indexOf(safe.charAt(0)) >= 0) safe = "'" + safe;
        return "\"" + safe + "\"";
    }

    private static String ownerName(Account a) {
        return a.getUser() == null ? a.getAccountNumber() : a.getUser().getFullName();
    }

    private static String hashOtp(String reference, String otp) {
        return sha256(reference + ":" + otp);
    }

    private static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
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
