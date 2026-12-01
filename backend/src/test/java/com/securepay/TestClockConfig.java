package com.securepay;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

/** Pins "now" to midday India time so the unusual-hour rule never makes tests flaky. */
@TestConfiguration
public class TestClockConfig {

    /** Tests use a throwaway in-memory database, never the developer's saved one in backend/data. */
    public static final String IN_MEMORY_DB =
            "spring.datasource.url=jdbc:h2:mem:securepay-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
                    + "DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000";

    @Bean
    @Primary
    public Clock testClock() {
        Instant noonIst = ZonedDateTime.of(2026, 6, 15, 12, 0, 0, 0, ZoneId.of("Asia/Kolkata")).toInstant();
        return Clock.fixed(noonIst, ZoneOffset.UTC);
    }
}
