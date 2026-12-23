package com.securepay.service;

import com.securepay.config.SecurePayProperties;
import com.securepay.dto.TransactionDtos.TransactionResult;
import com.securepay.dto.TransactionDtos.TransferRequest;
import com.securepay.exception.ApiException;
import com.securepay.model.*;
import com.securepay.model.ScheduledPayment.Frequency;
import com.securepay.repository.AccountRepository;
import com.securepay.repository.ScheduledPaymentRepository;
import com.securepay.repository.UserRepository;
import jakarta.validation.constraints.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.*;
import java.util.List;

/**
 * Scheduled and recurring transfers. A background job (SchedulingConfig) calls runDue() every 30 seconds.
 * Each run is a normal transfer through the full risk pipeline, with an idempotency key derived from the
 * schedule and run number, so a crash and retry can never pay twice.
 */
@Service
public class ScheduleService {

    private static final Logger log = LoggerFactory.getLogger(ScheduleService.class);
    private static final int MAX_ACTIVE = 20;

    public record ScheduleRequest(
            @NotNull Long fromAccountId,
            @NotBlank @Size(max = 20) String toAccountNumber,
            @NotNull @DecimalMin("0.01") @Digits(integer = 15, fraction = 2) BigDecimal amount,
            BankTransaction.Category category,
            @Size(max = 255) String description,
            @NotNull Frequency frequency,
            @NotNull LocalDate startDate,
            LocalDate endDate) {
    }

    public record ScheduleDto(Long id, Long fromAccountId, String fromAccountNumber, String toAccountNumber,
                              String toName, BigDecimal amount, String category, String description, String frequency,
                              Instant nextRunAt, int dayOfMonth, LocalDate endDate, String status, int runs, String lastStatus,
                              String lastMessage, Instant lastRunAt) {
    }

    private final ScheduledPaymentRepository repo;
    private final AccountRepository accounts;
    private final UserRepository users;
    private final TransactionService transactions;
    private final AlertService alerts;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final SecurePayProperties props;
    private final Clock clock;

    public ScheduleService(ScheduledPaymentRepository repo, AccountRepository accounts, UserRepository users,
                           TransactionService transactions, AlertService alerts, AuditService audit,
                           TransactionTemplate tx, SecurePayProperties props, Clock clock) {
        this.repo = repo;
        this.accounts = accounts;
        this.users = users;
        this.transactions = transactions;
        this.alerts = alerts;
        this.audit = audit;
        this.tx = tx;
        this.props = props;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<ScheduleDto> list(Long userId) {
        return repo.findByUserIdOrderByNextRunAtAsc(userId).stream().map(this::toDto).toList();
    }

    @Transactional
    public ScheduleDto create(Long userId, String deviceId, ScheduleRequest req) {
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        Account from = accounts.findById(req.fromAccountId()).filter(a -> a.isOwnedBy(userId))
                .orElseThrow(() -> ApiException.notFound("Account not found"));
        String toNumber = req.toAccountNumber().trim().toUpperCase();
        Account to = accounts.findByAccountNumber(toNumber).filter(a -> !a.isSystemAccount())
                .orElseThrow(() -> ApiException.notFound("Recipient account not found"));
        if (to.getId().equals(from.getId())) throw ApiException.badRequest("You cannot schedule a transfer to the same account");
        ZoneId zone = props.zone();
        LocalDate today = LocalDate.now(clock.withZone(zone));
        if (req.startDate().isBefore(today)) throw ApiException.badRequest("The start date cannot be in the past");
        if (req.startDate().isAfter(today.plusYears(1))) throw ApiException.badRequest("Start within the next 12 months");
        if (req.endDate() != null && req.endDate().isBefore(req.startDate())) {
            throw ApiException.badRequest("The end date must be after the start date");
        }
        long active = repo.findByUserIdOrderByNextRunAtAsc(userId).stream()
                .filter(s -> s.getStatus() == ScheduledPayment.Status.ACTIVE).count();
        if (active >= MAX_ACTIVE) throw ApiException.badRequest("You can have at most " + MAX_ACTIVE + " active schedules");

        // Run at 09:00 bank time on the start date, or within a minute if that time today has passed.
        Instant first = req.startDate().atTime(9, 0).atZone(zone).toInstant();
        if (first.isBefore(clock.instant())) first = clock.instant();
        BankTransaction.Category category = req.category() == null ? BankTransaction.Category.TRANSFER : req.category();
        ScheduledPayment s = repo.save(new ScheduledPayment(user, from, toNumber, req.amount(), category,
                req.description() == null || req.description().isBlank() ? null : req.description().trim(),
                req.frequency(), first, req.startDate().getDayOfMonth(), req.endDate(), DeviceService.normalise(deviceId), clock.instant()));
        audit.log(user.getEmail(), "SCHEDULE_CREATED", "schedule:" + s.getId(),
                req.frequency() + " " + req.amount() + " to " + toNumber + " from " + req.startDate());
        return toDto(s);
    }

    @Transactional
    public ScheduleDto setStatus(Long userId, Long id, ScheduledPayment.Status status) {
        ScheduledPayment s = repo.findById(id).filter(x -> x.getUser().getId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Schedule not found"));
        if (s.getStatus() == ScheduledPayment.Status.CANCELLED || s.getStatus() == ScheduledPayment.Status.COMPLETED) {
            throw ApiException.conflict("This schedule has already ended");
        }
        if (status == ScheduledPayment.Status.COMPLETED) throw ApiException.badRequest("Use PAUSED, ACTIVE or CANCELLED");
        if (status == ScheduledPayment.Status.ACTIVE && s.getNextRunAt().isBefore(clock.instant())) {
            s.setNextRunAt(clock.instant()); // resume: run the missed payment once, not once per missed period
        }
        s.setStatus(status);
        audit.log(s.getUser().getEmail(), "SCHEDULE_" + status, "schedule:" + id, null);
        return toDto(s);
    }

    /** Executes every due schedule. Returns how many ran. Safe to call concurrently thanks to idempotency keys. */
    public int runDue() {
        List<Long> due = repo.findDueIds(clock.instant());
        int ran = 0;
        for (Long id : due) {
            try {
                if (runOne(id)) ran++;
            } catch (RuntimeException e) {
                log.error("Scheduled payment {} could not run", id, e);
            }
        }
        return ran;
    }

    private boolean runOne(Long id) {
        record Job(Long userId, String deviceId, String key, TransferRequest request) {
        }
        Job job = tx.execute(status -> repo.findById(id)
                .filter(s -> s.getStatus() == ScheduledPayment.Status.ACTIVE && !s.getNextRunAt().isAfter(clock.instant()))
                .map(s -> new Job(s.getUser().getId(), s.getDeviceId(), "sched-" + s.getId() + "-" + (s.getRuns() + 1),
                        new TransferRequest(s.getFromAccount().getId(), s.getToAccountNumber(), s.getAmount(),
                                s.getCategory(), s.getDescription() == null ? "Scheduled transfer" : s.getDescription())))
                .orElse(null));
        if (job == null) return false;

        String resultStatus;
        String message;
        Long txnId = null;
        try {
            TransactionResult r = transactions.transfer(job.userId(), job.deviceId(), job.key(), job.request(), id);
            resultStatus = r.transaction().status();
            message = r.message();
            txnId = r.transaction().id();
        } catch (ApiException e) {
            resultStatus = "FAILED";
            message = e.getMessage();
        }
        String finalStatus = resultStatus;
        String finalMessage = message;
        Long finalTxn = txnId;
        tx.executeWithoutResult(status -> repo.findById(id).ifPresent(s -> {
            Instant now = clock.instant();
            s.recordRun(finalStatus, finalMessage, now);
            advance(s);
            Alert.Severity severity = "COMPLETED".equals(finalStatus) ? Alert.Severity.INFO : Alert.Severity.WARNING;
            alerts.notify(s.getUser(), "SCHEDULED_" + finalStatus, severity,
                    "Scheduled transfer of " + s.getAmount().toPlainString() + " to " + s.getToAccountNumber() + ": "
                            + finalMessage, finalTxn);
        }));
        return true;
    }

    /** Moves nextRunAt forward by one period, or ends the schedule. */
    void advance(ScheduledPayment s) {
        ZoneId zone = props.zone();
        ZonedDateTime current = s.getNextRunAt().atZone(zone);
        ZonedDateTime next = following(s, current);
        // If the job was down for a while, skip ahead instead of firing a burst of catch-up payments.
        while (next != null && next.toInstant().isBefore(clock.instant())) {
            next = following(s, next);
        }
        if (next == null || (s.getEndDate() != null && next.toLocalDate().isAfter(s.getEndDate()))) {
            s.setStatus(ScheduledPayment.Status.COMPLETED);
        } else {
            s.setNextRunAt(next.toInstant());
        }
    }

    /** The first run after the given one, or null when there is none. */
    private static ZonedDateTime following(ScheduledPayment s, ZonedDateTime run) {
        return switch (s.getFrequency()) {
            case ONCE -> null;
            case DAILY -> run.plusDays(1);
            case WEEKLY -> run.plusWeeks(1);
            case MONTHLY -> {
                // Always counted from the day the customer chose, never from the last run: otherwise a payment on the
                // 31st moves to the 28th in February and stays there. A late run (resumed after a pause) can still be
                // followed by this month's own payment.
                ZonedDateTime sameMonth = onDay(run, YearMonth.from(run), s.getDayOfMonth());
                yield sameMonth.isAfter(run) ? sameMonth : onDay(run, YearMonth.from(run).plusMonths(1), s.getDayOfMonth());
            }
        };
    }

    /** That day of the month at the run's time of day, or the month's last day when it is shorter. */
    private static ZonedDateTime onDay(ZonedDateTime run, YearMonth month, int day) {
        return month.atDay(Math.min(day, month.lengthOfMonth())).atTime(run.toLocalTime()).atZone(run.getZone());
    }

    private ScheduleDto toDto(ScheduledPayment s) {
        String toName = accounts.findByAccountNumber(s.getToAccountNumber())
                .map(a -> a.getUser() == null ? null : a.getUser().getFullName()).orElse(null);
        return new ScheduleDto(s.getId(), s.getFromAccount().getId(), s.getFromAccount().getAccountNumber(),
                s.getToAccountNumber(), toName, s.getAmount(), s.getCategory().name(), s.getDescription(),
                s.getFrequency().name(), s.getNextRunAt(), s.getDayOfMonth(), s.getEndDate(), s.getStatus().name(), s.getRuns(),
                s.getLastStatus(), s.getLastMessage(), s.getLastRunAt());
    }
}
