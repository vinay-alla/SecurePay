package com.securepay;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The concurrency cases on PostgreSQL 18, plus the rules the database itself enforces. Skipped without Docker. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {"securepay.scheduler.enabled=false",
        "securepay.jwt.secret=test-only-0123456789abcdef0123456789abcdef"})
@ActiveProfiles("postgres")
@Import(TestClockConfig.class)
class PostgresMoneySafetyTest extends MoneySafetyCases {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18-alpine");

    @Test
    void theDatabaseRefusesABalanceChangeWithoutALedgerEntry() {
        Person a = person("Asha", "100.00");
        assertThatThrownBy(() -> jdbc.update("UPDATE accounts SET balance_paise = 999900 WHERE id = ?", a.account().id()))
                .hasMessageContaining("its ledger says 10000");
    }

    @Test
    void theDatabaseRefusesANegativeOrOverheldCustomerBalance() {
        Person a = person("Asha", "100.00");
        assertThatThrownBy(() -> jdbc.update("UPDATE accounts SET balance_paise = -1 WHERE id = ?", a.account().id()))
                .hasMessageContaining("chk_never_overdrawn");
        assertThatThrownBy(() -> jdbc.update("UPDATE accounts SET held_balance_paise = 10001 WHERE id = ?", a.account().id()))
                .hasMessageContaining("chk_never_overdrawn");
    }

    @Test
    void theLedgerAndTheAuditLogAreAppendOnly() {
        person("Asha", "100.00");
        assertThatThrownBy(() -> jdbc.update("UPDATE ledger_entries SET amount_paise = 1")).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM ledger_entries")).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE ledger_entries")).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM audit_logs")).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE audit_logs")).hasMessageContaining("append-only");
    }
}
