package com.securepay;

import com.securepay.dto.AccountDtos.AccountDto;
import com.securepay.dto.AccountDtos.MoneyRequest;
import com.securepay.dto.AuthDtos.ClientInfo;
import com.securepay.dto.AuthDtos.LoginRequest;
import com.securepay.dto.AuthDtos.RegisterRequest;
import com.securepay.dto.TransactionDtos.TransactionResult;
import com.securepay.dto.TransactionDtos.TransferRequest;
import com.securepay.repository.UserRepository;
import com.securepay.service.AccountService;
import com.securepay.service.AdminService;
import com.securepay.service.AuthService;
import com.securepay.service.DemoResetService;
import com.securepay.service.StatementService;
import com.securepay.service.TransactionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The other tests run on H2 in PostgreSQL mode. This class runs against a real PostgreSQL 18 (the version Render runs) in a throwaway
 * container, covering what H2 cannot prove: the Flyway migrations, row locking under concurrent payments, and the
 * PostgreSQL branch of the public-demo reset (TRUNCATE ... CONTINUE IDENTITY CASCADE). Skipped without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "securepay.scheduler.enabled=false",
        "securepay.demo.public-demo=true",
        "securepay.security.login-requests-per-minute=1000",
        "securepay.jwt.secret=test-only-0123456789abcdef0123456789abcdef"})
@ActiveProfiles("postgres")
@Import(TestClockConfig.class)
class PostgresIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18-alpine");

    private static final String PASSWORD = "Test@12345";
    private static final String DEVICE = "device-registered";
    private static final ClientInfo CLIENT = new ClientInfo("127.0.0.1", "JUnit", DEVICE);

    @Autowired AuthService auth;
    @Autowired AccountService accounts;
    @Autowired TransactionService transactions;
    @Autowired AdminService admin;
    @Autowired StatementService statements;
    @Autowired com.securepay.service.TrainingDataService trainingData;
    @Autowired DemoResetService demoReset;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;

    @Test
    void migrationsRunAndTheDemoIsSeeded() {
        assertThat(jdbc.queryForObject("SELECT version()", String.class)).startsWith("PostgreSQL 18");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = FALSE", Integer.class)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT MAX(CAST(version AS INT)) FROM flyway_schema_history", Integer.class)).isGreaterThanOrEqualTo(5);
        assertThat(users.findByEmailIgnoreCase("demo@securepay.local")).isPresent();
        assertThat(auth.login(new LoginRequest("demo@securepay.local", "Demo@12345"), CLIENT).token()).isNotBlank();
    }

    @Test
    void concurrentPaymentsNeverOverdrawOnRealRowLocks() throws Exception {
        Long alice = register("Alice");
        Long bob = register("Bob");
        AccountDto aliceAcc = accounts.listMine(alice).get(0);
        AccountDto bobAcc = accounts.listMine(bob).get(0);
        transactions.deposit(alice, key(), aliceAcc.id(), new MoneyRequest(new BigDecimal("1000.00"), null));

        int threads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<TransactionResult>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                try {
                    return transactions.transfer(alice, DEVICE, key(), new TransferRequest(aliceAcc.id(),
                            bobAcc.accountNumber(), new BigDecimal("200.00"), null, "race"));
                } catch (RuntimeException e) {
                    return null; // a lock timeout is acceptable; an inconsistent ledger is not
                }
            }));
        }
        start.countDown();
        long completed = 0;
        for (Future<TransactionResult> f : futures) {
            TransactionResult r = f.get(60, TimeUnit.SECONDS);
            if (r != null && "COMPLETED".equals(r.transaction().status())) completed++;
        }
        pool.shutdown();

        AccountDto after = accounts.getMine(alice, aliceAcc.id());
        BigDecimal bobBalance = accounts.listMine(bob).get(0).balance();
        assertThat(completed).isLessThanOrEqualTo(5); // 5 x 200 uses up the 1000 exactly
        assertThat(after.balance().add(bobBalance)).isEqualByComparingTo("1000.00");
        assertThat(after.balance()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        assertThat(after.availableBalance()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        assertThat(admin.reconcile().problems()).isEmpty();
    }

    /** H2 lets a read-only transaction write; PostgreSQL refuses, so every statement download failed there. */
    @Test
    void aStatementDownloadIsRecordedInTheAuditLog() {
        Long carol = register("Carol");
        AccountDto account = accounts.listMine(carol).get(0);
        transactions.deposit(carol, key(), account.id(), new MoneyRequest(new BigDecimal("75.00"), null));

        var statement = statements.build(carol, account.id(), LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30));

        assertThat(statement.closingPaise()).isEqualTo(7500);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action = 'STATEMENT_DOWNLOADED' AND target = ?",
                Integer.class, account.accountNumber())).isOne();
    }

    @Test
    void analystDecisionsCanBeExportedForTraining() {
        Long carol = register("Carol");
        AccountDto from = accounts.listMine(carol).get(0);
        AccountDto to = accounts.listMine(register("Dave")).get(0);
        transactions.deposit(carol, key(), from.id(), new MoneyRequest(new BigDecimal("200000.00"), null));
        var held = transactions.transfer(carol, "device-unknown", key(),
                new TransferRequest(from.id(), to.accountNumber(), new BigDecimal("64000.00"), null, null));
        transactions.review("analyst@test", held.transaction().id(), false, "Customer did not make it");

        assertThat(trainingData.csv("analyst@test").lines()).filteredOn(l -> l.startsWith("64000.0,"))
                .singleElement().asString().endsWith(",1");
    }

    @Test
    void publicDemoResetWorksOnPostgres() {
        String email = "visitor-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
        Long visitor = register(email);
        Long demoBefore = users.findByEmailIgnoreCase("demo@securepay.local").orElseThrow().getId();

        jdbc.update("UPDATE demo_state SET last_reset_at = TIMESTAMP WITH TIME ZONE '2000-01-01 00:00:00+00'");
        demoReset.catchUp(); // as if the server had slept through 03:00

        assertThat(users.findById(visitor)).isEmpty();
        Long demoAfter = users.findByEmailIgnoreCase("demo@securepay.local").orElseThrow().getId();
        assertThat(demoAfter).isGreaterThan(demoBefore); // ids keep counting, so old tokens point at nobody
        assertThat(auth.login(new LoginRequest("demo@securepay.local", "Demo@12345"), CLIENT).token()).isNotBlank();
        assertThat(admin.reconcile().problems()).isEmpty();
    }

    private Long register(String nameOrEmail) {
        String email = nameOrEmail.contains("@") ? nameOrEmail
                : nameOrEmail.toLowerCase() + "-" + UUID.randomUUID() + "@test.local";
        return auth.register(new RegisterRequest("Pg User", email, PASSWORD), CLIENT).user().id();
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
