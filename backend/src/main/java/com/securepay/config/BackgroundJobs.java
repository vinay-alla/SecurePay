package com.securepay.config;

import com.securepay.service.PayService;
import com.securepay.service.ScheduleService;
import com.securepay.service.SessionService;
import com.securepay.service.TransactionService;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * Every 30 seconds: run due scheduled payments, expire old requests and sessions, and release funds held by one-time
 * code checks that were never completed. With several servers, one at a time does the round (see JobLockConfig).
 */
@Component
public class BackgroundJobs {

    public static final String LOCK = "background-jobs";
    private static final Logger log = LoggerFactory.getLogger(BackgroundJobs.class);

    private final ScheduleService schedules;
    private final TransactionService transactions;
    private final PayService payments;
    private final SessionService sessions;
    private final JdbcTemplate jdbc;

    public BackgroundJobs(ScheduleService schedules, TransactionService transactions, PayService payments,
                          SessionService sessions, JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.schedules = schedules;
        this.transactions = transactions;
        this.payments = payments;
        this.sessions = sessions;
    }

    /** lockAtMostFor only matters if a server dies in the middle: the others take over after that time. */
    @Scheduled(initialDelay = 15_000, fixedDelayString = "${securepay.scheduler.delay-ms:30000}")
    @SchedulerLock(name = LOCK, lockAtMostFor = "PT10M")
    public void tick() {
        try {
            int ran = schedules.runDue();
            payments.expireOld();
            sessions.deleteOld();
            int expired = 0;
            for (Long id : transactions.expiredPendingIds()) {
                if (transactions.expirePending(id)) expired++;
            }
            if (ran > 0 || expired > 0) log.info("Scheduler: {} scheduled payment(s) run, {} expired OTP hold(s) released", ran, expired);
        } catch (RuntimeException e) {
            log.error("Scheduler tick failed", e);
        } finally {
            jdbc.update("UPDATE shedlock SET last_run_at = ? WHERE name = ?", OffsetDateTime.now(ZoneOffset.UTC), LOCK);
        }
    }

    /** When any server last finished a round (admin health page); null if none has yet. */
    public Instant lastRun() {
        return jdbc.queryForList("SELECT last_run_at FROM shedlock WHERE name = ? AND last_run_at IS NOT NULL", OffsetDateTime.class, LOCK)
                .stream().findFirst().map(OffsetDateTime::toInstant).orElse(null);
    }
}
