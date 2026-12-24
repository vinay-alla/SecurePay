package com.securepay.service;

import com.securepay.config.DataSeeder;
import com.securepay.config.SecurePayProperties;
import com.securepay.live.LiveUpdates;
import com.securepay.security.RateLimiter;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Locale;

/**
 * Public demo: wipes every table and re-seeds the demo data on a schedule (daily at 03:00 bank time by default),
 * so the shared demo starts each day clean whatever visitors did to it.
 *
 * <ul>
 *   <li>Every table is emptied except Flyway's history, the job locks and the fraud rules; the rules go back to their defaults,
 *       undoing any admin edits.</li>
 *   <li>A free server is usually asleep at 03:00. The time of the last reset is stored, and a missed one runs at the
 *       next start, before the server reports itself ready.</li>
 *   <li>Row ids keep counting up (CONTINUE IDENTITY), so a token issued before the reset names a user id that no
 *       longer exists and is rejected: everyone is signed out.</li>
 *   <li>Remembered PINs and the rate-limit and mail counters are cleared too.</li>
 *   <li>With several servers one of them does it (see JobLockConfig), and only if it has not been done yet.</li>
 * </ul>
 * Only runs when securepay.demo.public-demo=true.
 */
@Service
public class DemoResetService {

    private static final Logger log = LoggerFactory.getLogger(DemoResetService.class);
    static final String LOCK = "demo-reset";
    private static final List<String> KEEP = List.of("flyway_schema_history", "fraud_rules", "demo_state", "shedlock");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final DataSeeder seeder;
    private final PinService pins;
    private final RateLimiter rateLimits;
    private final LiveUpdates live;
    private final SecurePayProperties props;
    private final Clock clock;

    public DemoResetService(JdbcTemplate jdbc, TransactionTemplate tx, DataSeeder seeder, PinService pins,
                            RateLimiter rateLimits, LiveUpdates live,
                            SecurePayProperties props, Clock clock) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.seeder = seeder;
        this.pins = pins;
        this.rateLimits = rateLimits;
        this.live = live;
        this.props = props;
        this.clock = clock;
    }

    /** Runs the reset that came due while the server was asleep or down, if there was one. */
    @EventListener(ApplicationReadyEvent.class)
    @SchedulerLock(name = LOCK)
    public void catchUp() {
        if (!props.demo().publicDemo()) return;
        Instant due = nextAfter(lastReset());
        if (due != null && !due.isAfter(clock.instant())) {
            log.info("Running the demo reset due at {}", due);
            reset();
        }
    }

    @Scheduled(cron = "${securepay.demo.reset-cron}", zone = "${securepay.timezone}")
    @SchedulerLock(name = LOCK)
    public void scheduledReset() {
        catchUp();
    }

    /** Empties the database and re-seeds it. */
    public synchronized void reset() {
        long started = System.currentTimeMillis();
        tx.executeWithoutResult(status -> {
            List<String> tables = tables();
            if (postgres()) {
                // The audit log and the ledger refuse to be emptied unless this transaction says it means to.
                jdbc.execute("SET LOCAL securepay.allow_truncate = 'on'");
                jdbc.execute("TRUNCATE TABLE " + String.join(", ", tables) + " CONTINUE IDENTITY CASCADE");
            } else {
                jdbc.execute("SET REFERENTIAL_INTEGRITY FALSE");
                try {
                    tables.forEach(t -> jdbc.execute("TRUNCATE TABLE " + t + " CONTINUE IDENTITY"));
                } finally {
                    jdbc.execute("SET REFERENTIAL_INTEGRITY TRUE");
                }
            }
            jdbc.update("UPDATE fraud_rules SET points = default_points, threshold = default_threshold, "
                    + "enabled = default_enabled WHERE default_points IS NOT NULL");
            jdbc.update("UPDATE demo_state SET last_reset_at = ?", clock.instant().atOffset(ZoneOffset.UTC));
        });
        seeder.run(null);
        pins.forgetAll();
        rateLimits.reset();
        live.recheckAll(); // everyone signed in before the reset no longer exists
        log.info("Demo data reset in {} ms", System.currentTimeMillis() - started);
    }

    /** When the next scheduled reset happens (null when this is not a public demo). */
    public Instant nextReset() {
        if (!props.demo().publicDemo()) return null;
        return nextAfter(clock.instant());
    }

    private Instant nextAfter(Instant time) {
        ZonedDateTime next = CronExpression.parse(props.demo().resetCron()).next(time.atZone(props.zone()));
        return next == null ? null : next.toInstant();
    }

    private Instant lastReset() {
        return jdbc.queryForObject("SELECT last_reset_at FROM demo_state", OffsetDateTime.class).toInstant();
    }

    private List<String> tables() {
        // Table names are read from the database's own catalogue, never from user input.
        return jdbc.queryForList("SELECT table_name FROM information_schema.tables "
                        + "WHERE table_schema = CURRENT_SCHEMA AND table_type = 'BASE TABLE'", String.class)
                .stream().map(t -> t.toLowerCase(Locale.ROOT))
                .filter(t -> !KEEP.contains(t))
                .filter(t -> t.matches("[a-z_][a-z0-9_]*"))
                .toList();
    }

    private boolean postgres() {
        return Boolean.TRUE.equals(jdbc.execute((Connection c) ->
                c.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT).contains("postgres")));
    }
}
