package com.securepay;

import com.securepay.config.BackgroundJobs;
import com.securepay.service.DemoResetService;
import com.securepay.service.InsightService;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** Timed jobs run on one server at a time. The lock is taken here by hand, as another server on the same database would. */
@SpringBootTest(properties = {"securepay.scheduler.enabled=false", "securepay.demo.public-demo=true",
        "spring.datasource.url=jdbc:h2:mem:securepay-locks;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
                + "DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"})
@Import(TestClockConfig.class)
class JobLockTest {

    @Autowired LockProvider locks;
    @Autowired BackgroundJobs jobs;
    @Autowired DemoResetService demoReset;
    @Autowired InsightService insights;
    @Autowired JdbcTemplate jdbc;

    private SimpleLock anotherServerHolds(String name) {
        return locks.lock(new LockConfiguration(Instant.now(), name, Duration.ofMinutes(5), Duration.ZERO)).orElseThrow();
    }

    /** A session that ended long ago; every round of the background jobs deletes those. */
    private void oldSession() {
        jdbc.update("INSERT INTO user_sessions (selector, user_id, rotated_at, token_hash, created_at, last_used_at, expires_at) "
                + "SELECT 'old', MIN(id), TIMESTAMP WITH TIME ZONE '2026-01-01 00:00:00+00', 'old', TIMESTAMP WITH TIME ZONE '2026-01-01 00:00:00+00', TIMESTAMP WITH TIME ZONE '2026-01-01 00:00:00+00', "
                + "TIMESTAMP WITH TIME ZONE '2026-01-02 00:00:00+00' FROM users");
    }

    private long oldSessions() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM user_sessions WHERE token_hash = 'old'", Long.class);
    }

    @Test
    void theBackgroundRoundIsSkippedWhileAnotherServerIsDoingIt() {
        oldSession();
        SimpleLock other = anotherServerHolds("background-jobs");
        jobs.tick();
        assertThat(oldSessions()).isOne();

        other.unlock();
        jobs.tick();
        assertThat(oldSessions()).isZero();
        assertThat(insights.health().schedulerLastRun()).isBetween(Instant.now().minusSeconds(60), Instant.now().plusSeconds(1));
        jobs.tick(); // released afterwards, so the next round is not held up
    }

    @Test
    void theDemoResetRunsOnOneServerAndOnlyOnce() {
        jdbc.update("UPDATE demo_state SET last_reset_at = TIMESTAMP WITH TIME ZONE '2026-06-01 00:00:00+00'");
        long firstUser = newestUser();
        SimpleLock other = anotherServerHolds("demo-reset");
        demoReset.scheduledReset();
        demoReset.catchUp();
        assertThat(newestUser()).isEqualTo(firstUser);

        other.unlock();
        demoReset.scheduledReset();
        long afterReset = newestUser();
        assertThat(afterReset).isGreaterThan(firstUser);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM shedlock WHERE name = 'demo-reset'", Long.class)).isOne();

        demoReset.scheduledReset(); // the timer of the second server, a moment later
        assertThat(newestUser()).isEqualTo(afterReset);
    }

    private long newestUser() {
        return jdbc.queryForObject("SELECT MAX(id) FROM users", Long.class);
    }
}
