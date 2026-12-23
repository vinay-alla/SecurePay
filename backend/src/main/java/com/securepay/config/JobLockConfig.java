package com.securepay.config;

import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Methods marked {@code @SchedulerLock} run on one server at a time; a server that finds the lock taken skips that round.
 * The locks are rows in the application's own database and use its clock, so this needs no Redis.
 */
@Configuration
@EnableSchedulerLock(defaultLockAtMostFor = "PT10M")
public class JobLockConfig {

    @Bean
    public LockProvider lockProvider(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(jdbc).withTransactionManager(transactions).usingDbTime().build());
    }
}
