package com.securepay.service;

import com.securepay.config.SecurePayProperties;
import com.securepay.model.BankTransaction.Category;
import com.securepay.model.ScheduledPayment;
import com.securepay.model.ScheduledPayment.Frequency;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A monthly payment keeps the day it was set up for; a month without that day uses its last day, and only that month. */
class MonthlyScheduleTest {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    @Test
    void the31stUsesTheLastDayOfShorterMonthsAndThenReturnsToThe31st() {
        assertThat(nextRuns("2027-01-31", 12)).containsExactly("2027-02-28", "2027-03-31", "2027-04-30", "2027-05-31",
                "2027-06-30", "2027-07-31", "2027-08-31", "2027-09-30", "2027-10-31", "2027-11-30", "2027-12-31", "2028-01-31");
    }

    @Test
    void februaryHas29DaysInALeapYear() {
        assertThat(nextRuns("2027-12-31", 3)).containsExactly("2028-01-31", "2028-02-29", "2028-03-31");
        assertThat(nextRuns("2028-01-30", 2)).containsExactly("2028-02-29", "2028-03-30");
        assertThat(nextRuns("2027-01-29", 2)).containsExactly("2027-02-28", "2027-03-29");
        // Set up on 29 February itself: the 29th of every month, and 28 February in ordinary years.
        List<String> runs = nextRuns("2028-02-29", 12);
        assertThat(runs.get(0)).isEqualTo("2028-03-29");
        assertThat(runs.get(11)).isEqualTo("2029-02-28");
    }

    @Test
    void ordinaryDaysAreUnchanged() {
        assertThat(nextRuns("2027-01-05", 3)).containsExactly("2027-02-05", "2027-03-05", "2027-04-05");
    }

    /** Paused over 28 February and resumed on 10 March: the missed payment runs once, then 31 March is paid as normal. */
    @Test
    void resumingLateDoesNotMoveTheDay() {
        ScheduledPayment s = monthly("2027-01-31");
        s.setNextRunAt(at("2027-03-10"));
        service("2027-03-10").advance(s);
        assertThat(day(s)).isEqualTo("2027-03-31");
    }

    @Test
    void afterALongOutageItSkipsAheadToTheSameDay() {
        ScheduledPayment s = monthly("2027-01-31");
        s.setNextRunAt(at("2027-02-28"));
        service("2027-06-05").advance(s);
        assertThat(day(s)).isEqualTo("2027-06-30");
    }

    /** Schedules from before the fix: the day is recovered from the audit log, which recorded the chosen start date. */
    @ParameterizedTest
    @CsvSource({"MONTHLY 100.00 to SP2 from 2026-08-31, 31", "'', 30"})
    void olderSchedulesGetTheirOriginalDayBack(String details, int expected) {
        var db = new DriverManagerDataSource("jdbc:h2:mem:sched-" + expected
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(db).locations("classpath:db/migration").target("11").load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(db);
        jdbc.update("INSERT INTO users (id, full_name, email, password_hash, role, status, created_at) "
                + "VALUES (1, 'A', 'a@test.local', 'x', 'CUSTOMER', 'ACTIVE', CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO accounts (id, account_number, user_id, account_type, balance_paise, held_balance_paise, status, created_at) "
                + "VALUES (1, 'SP1', 1, 'SAVINGS', 0, 0, 'ACTIVE', CURRENT_TIMESTAMP)");
        // Drifted from the 31st to the 30th. 03:30 UTC is 09:00 in India.
        jdbc.update("INSERT INTO scheduled_payments (id, user_id, from_account_id, to_account_number, amount_paise, category, "
                + "frequency, next_run_at, status, created_at) VALUES (7, 1, 1, 'SP2', 10000, 'RENT', 'MONTHLY', "
                + "TIMESTAMP WITH TIME ZONE '2026-12-30 03:30:00+00', 'ACTIVE', CURRENT_TIMESTAMP)");
        if (!details.isEmpty()) {
            jdbc.update("INSERT INTO audit_logs (actor, action, target, details, created_at) "
                    + "VALUES ('a@test.local', 'SCHEDULE_CREATED', 'schedule:7', ?, CURRENT_TIMESTAMP)", details);
        }
        Flyway.configure().dataSource(db).locations("classpath:db/migration").load().migrate();
        assertThat(jdbc.queryForObject("SELECT day_of_month FROM scheduled_payments WHERE id = 7", Integer.class)).isEqualTo(expected);
    }

    private static List<String> nextRuns(String start, int count) {
        ScheduledPayment s = monthly(start);
        ScheduleService service = service(start);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            service.advance(s);
            out.add(day(s));
        }
        return out;
    }

    private static ScheduledPayment monthly(String start) {
        return new ScheduledPayment(null, null, "SP1", new BigDecimal("100.00"), Category.RENT, null, Frequency.MONTHLY,
                at(start), LocalDate.parse(start).getDayOfMonth(), null, null, at(start));
    }

    private static ScheduleService service(String today) {
        SecurePayProperties props = mock(SecurePayProperties.class);
        when(props.zone()).thenReturn(INDIA);
        return new ScheduleService(null, null, null, null, null, null, null, props, Clock.fixed(at(today), INDIA));
    }

    private static Instant at(String date) {
        return LocalDate.parse(date).atTime(9, 0).atZone(INDIA).toInstant();
    }

    private static String day(ScheduledPayment s) {
        assertThat(s.getNextRunAt().atZone(INDIA).getHour()).isEqualTo(9);
        return s.getNextRunAt().atZone(INDIA).toLocalDate().toString();
    }
}
