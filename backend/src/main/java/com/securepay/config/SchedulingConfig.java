package com.securepay.config;

import com.securepay.service.ScheduleService;
import com.securepay.service.TransactionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Background jobs: run due scheduled payments, and release funds held by OTP checks that were never completed.
 * Disable with securepay.scheduler.enabled=false (the tests do, and call the services directly).
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "securepay.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {

    private static final Logger log = LoggerFactory.getLogger(SchedulingConfig.class);
    public static final AtomicReference<Instant> LAST_RUN = new AtomicReference<>();

    private final ScheduleService schedules;
    private final TransactionService transactions;
    private final com.securepay.service.PayService payments;
    private final com.securepay.service.SessionService sessions;

    public SchedulingConfig(ScheduleService schedules, TransactionService transactions,
                            com.securepay.service.PayService payments,
                            com.securepay.service.SessionService sessions) {
        this.sessions = sessions;
        this.schedules = schedules;
        this.transactions = transactions;
        this.payments = payments;
    }

    @Scheduled(initialDelay = 15_000, fixedDelayString = "${securepay.scheduler.delay-ms:30000}")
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
            LAST_RUN.set(Instant.now());
        }
    }
}
