package com.securepay;

import com.securepay.dto.AccountDtos.AccountDto;
import com.securepay.dto.AccountDtos.MoneyRequest;
import com.securepay.dto.AuthDtos.AuthResponse;
import com.securepay.dto.AuthDtos.ChangePasswordRequest;
import com.securepay.dto.AuthDtos.ClientInfo;
import com.securepay.dto.AuthDtos.RegisterRequest;
import com.securepay.dto.TransactionDtos.TransactionResult;
import com.securepay.dto.TransactionDtos.TransferRequest;
import com.securepay.service.AccountService;
import com.securepay.service.AdminService;
import com.securepay.service.AuthService;
import com.securepay.service.TransactionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"securepay.scheduler.enabled=false", TestClockConfig.IN_MEMORY_DB})
@Import(TestClockConfig.class)
class TransactionFlowTest {

    private static final String PASSWORD = "Test@12345";
    private static final String TRUSTED_DEVICE = "device-registered";
    private static final String NEW_DEVICE = "device-never-seen";

    @Autowired AuthService auth;
    @Autowired AccountService accounts;
    @Autowired TransactionService transactions;
    @Autowired AdminService admin;

    Long alice;
    Long bob;
    AccountDto aliceAcc;
    AccountDto bobAcc;

    @BeforeEach
    void setUp() {
        alice = register("Alice");
        bob = register("Bob");
        aliceAcc = accounts.listMine(alice).get(0);
        bobAcc = accounts.listMine(bob).get(0);
    }

    @Test
    void lowRiskTransferCompletesAndLedgerStaysBalanced() {
        deposit(alice, aliceAcc.id(), "10000.00");

        TransactionResult r = transfer(alice, TRUSTED_DEVICE, key(), "500.00");

        assertThat(r.transaction().status()).isEqualTo("COMPLETED");
        assertThat(r.risk().finalScore()).isLessThan(30);
        assertThat(balance(alice)).isEqualByComparingTo("9500.00");
        assertThat(balance(bob)).isEqualByComparingTo("500.00");
        assertThat(admin.reconcile().balanced()).isTrue();
    }

    @Test
    void sameIdempotencyKeyNeverMovesMoneyTwice() {
        deposit(alice, aliceAcc.id(), "10000.00");
        String key = key();

        TransactionResult first = transfer(alice, TRUSTED_DEVICE, key, "700.00");
        TransactionResult second = transfer(alice, TRUSTED_DEVICE, key, "700.00");

        assertThat(second.replayed()).isTrue();
        assertThat(second.transaction().id()).isEqualTo(first.transaction().id());
        assertThat(balance(alice)).isEqualByComparingTo("9300.00");
    }

    @Test
    void insufficientFundsFailsWithoutMovingMoney() {
        deposit(alice, aliceAcc.id(), "1000.00");

        TransactionResult r = transfer(alice, TRUSTED_DEVICE, key(), "5000.00");

        assertThat(r.transaction().status()).isEqualTo("FAILED");
        assertThat(r.transaction().failureReason()).contains("Insufficient funds");
        assertThat(balance(alice)).isEqualByComparingTo("1000.00");
        assertThat(balance(bob)).isEqualByComparingTo("0.00");
    }

    @Test
    void frozenAccountCannotSendEvenAtLowRisk() {
        deposit(alice, aliceAcc.id(), "1000.00");
        accounts.freezeMine(alice, aliceAcc.id());

        TransactionResult r = transfer(alice, TRUSTED_DEVICE, key(), "100.00");

        assertThat(r.transaction().status()).isEqualTo("FAILED");
        assertThat(r.transaction().failureReason()).contains("frozen");
    }

    @Test
    void mediumRiskNeedsOtpAndCompletesAfterCorrectCode() {
        deposit(alice, aliceAcc.id(), "10000.00");

        // new recipient (20) + unrecognised device (15) + 95% of balance (10) = 45 -> MEDIUM
        TransactionResult r = transfer(alice, NEW_DEVICE, key(), "9500.00");
        assertThat(r.transaction().status()).isEqualTo("PENDING_VERIFICATION");
        assertThat(r.demoOtp()).hasSize(6);
        assertThat(accounts.getMine(alice, aliceAcc.id()).availableBalance()).isEqualByComparingTo("500.00");

        String wrong = r.demoOtp().equals("000000") ? "111111" : "000000";
        TransactionResult bad = transactions.verifyOtp(alice, r.transaction().id(), wrong);
        assertThat(bad.transaction().status()).isEqualTo("PENDING_VERIFICATION");
        assertThat(bad.message()).contains("Incorrect code");

        TransactionResult ok = transactions.verifyOtp(alice, r.transaction().id(), r.demoOtp());
        assertThat(ok.transaction().status()).isEqualTo("COMPLETED");
        assertThat(balance(alice)).isEqualByComparingTo("500.00");
        assertThat(balance(bob)).isEqualByComparingTo("9500.00");
    }

    @Test
    void highRiskIsHeldUntilAnAnalystApproves() {
        deposit(alice, aliceAcc.id(), "100000.00");

        // large with no history (25) + new recipient (20) + unrecognised device (15) = 60 -> HIGH
        TransactionResult r = transfer(alice, NEW_DEVICE, key(), "60000.00");
        assertThat(r.transaction().status()).isEqualTo("HELD");
        assertThat(r.risk().reasons()).isNotEmpty();
        assertThat(accounts.getMine(alice, aliceAcc.id()).heldBalance()).isEqualByComparingTo("60000.00");
        assertThat(balance(bob)).isEqualByComparingTo("0.00");

        TransactionResult approved = transactions.review("analyst@test", r.transaction().id(), true, "Customer confirmed by phone");
        assertThat(approved.transaction().status()).isEqualTo("COMPLETED");
        assertThat(balance(alice)).isEqualByComparingTo("40000.00");
        assertThat(balance(bob)).isEqualByComparingTo("60000.00");
        assertThat(accounts.getMine(alice, aliceAcc.id()).heldBalance()).isEqualByComparingTo("0.00");
    }

    @Test
    void criticalRiskAfterPasswordChangeIsDeclined() {
        deposit(alice, aliceAcc.id(), "100000.00");
        auth.changePassword(alice, new ChangePasswordRequest(PASSWORD, "Changed@98765"), new ClientInfo("127.0.0.1", "JUnit", "x"));

        // 25 + 20 + 15 + 10 (drain) + 20 (password just changed) = 90 -> CRITICAL
        TransactionResult r = transfer(alice, NEW_DEVICE, key(), "95000.00");

        assertThat(r.transaction().status()).isEqualTo("DECLINED");
        assertThat(r.risk().level()).isEqualTo("CRITICAL");
        assertThat(balance(alice)).isEqualByComparingTo("100000.00");
    }

    @Test
    void concurrentTransfersNeverOverdrawOrUnbalanceTheLedger() throws Exception {
        deposit(alice, aliceAcc.id(), "1000.00");
        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                try {
                    return transfer(alice, TRUSTED_DEVICE, key(), "200.00");
                } catch (RuntimeException e) {
                    return null; // a lock timeout is an acceptable outcome; inconsistency is not
                }
            }));
        }
        start.countDown();
        for (Future<?> f : futures) f.get(60, TimeUnit.SECONDS);
        pool.shutdown();

        AccountDto a = accounts.getMine(alice, aliceAcc.id());
        BigDecimal b = balance(bob);
        assertThat(a.balance().add(b)).isEqualByComparingTo("1000.00");
        assertThat(a.availableBalance()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        assertThat(a.balance()).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        assertThat(admin.reconcile().problems()).isEmpty();
    }

    // ---------------------------------------------------------------- helpers

    private Long register(String name) {
        String email = name.toLowerCase() + "-" + UUID.randomUUID() + "@test.local";
        AuthResponse r = auth.register(new RegisterRequest(name, email, PASSWORD),
                new ClientInfo("127.0.0.1", "JUnit", TRUSTED_DEVICE));
        return r.user().id();
    }

    private void deposit(Long user, Long accountId, String amount) {
        transactions.deposit(user, key(), accountId, new MoneyRequest(new BigDecimal(amount), null));
    }

    private TransactionResult transfer(Long user, String device, String key, String amount) {
        return transactions.transfer(user, device, key,
                new TransferRequest(aliceAcc.id(), bobAcc.accountNumber(), new BigDecimal(amount), null, "test"));
    }

    private BigDecimal balance(Long user) {
        return accounts.listMine(user).get(0).balance();
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
