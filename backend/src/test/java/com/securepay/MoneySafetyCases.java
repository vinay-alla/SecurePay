package com.securepay;

import com.securepay.dto.AccountDtos.AccountDto;
import com.securepay.dto.AccountDtos.MoneyRequest;
import com.securepay.dto.AuthDtos.ClientInfo;
import com.securepay.dto.AuthDtos.LoginRequest;
import com.securepay.dto.AuthDtos.RegisterRequest;
import com.securepay.dto.PayDtos.RequestMoney;
import com.securepay.dto.PayDtos.PayRequestPayment;
import com.securepay.dto.TransactionDtos.TransactionResult;
import com.securepay.dto.TransactionDtos.TransferRequest;
import com.securepay.exception.ApiException;
import com.securepay.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What must hold when many requests arrive at the same moment: no negative balance, no payment made twice, no
 * request paid twice, no extra guesses past a lockout. Every case runs on H2 (MoneySafetyTest) and on real
 * PostgreSQL row locks (PostgresMoneySafetyTest).
 */
abstract class MoneySafetyCases {

    static final String PASSWORD = "Test@12345";
    static final String PIN = "7391";
    static final String DEVICE = "device-registered";
    static final ClientInfo CLIENT = new ClientInfo("127.0.0.1", "JUnit", DEVICE);

    record Person(Long id, String email, AccountDto account) {
    }

    @Autowired AuthService auth;
    @Autowired PayService pay;
    @Autowired PinService pins;
    @Autowired AccountService accounts;
    @Autowired TransactionService transactions;
    @Autowired AdminService admin;
    @Autowired JdbcTemplate jdbc;

    @Test
    void transfersBothWaysAtOnceNeverOverdrawDeadlockOrLoseMoney() throws Exception {
        Person a = person("Asha", "1000.00");
        Person b = person("Bala", "1000.00");
        List<Object> results = atOnce(16, i -> () -> i % 2 == 0 ? transfer(a, b, key(), "300.00") : transfer(b, a, key(), "300.00"));

        assertThat(results).allMatch(r -> r instanceof TransactionResult);
        assertThat(available(a)).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        assertThat(available(b)).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        assertThat(balance(a).add(balance(b))).isEqualByComparingTo("2000.00");
        assertThat(admin.reconcile().problems()).isEmpty();
    }

    @Test
    void spendingTheSameMoneyManyTimesAtOnceOnlyWorksOnce() throws Exception {
        Person a = person("Asha", "100.00");
        Person b = person("Bala", null);
        List<Object> results = atOnce(12, i -> () -> transfer(a, b, key(), "100.00"));

        long accepted = results.stream().map(TransactionResult.class::cast)
                .filter(r -> !List.of("FAILED", "DECLINED").contains(r.transaction().status())).count();
        assertThat(accepted).isEqualTo(1);
        assertThat(balance(a).add(balance(b))).isEqualByComparingTo("100.00");
        assertThat(available(a)).isEqualByComparingTo("0.00");
    }

    @Test
    void theSameRequestSentManyTimesAtOnceMovesMoneyOnceAndEveryoneGetsTheSameAnswer() throws Exception {
        Person a = person("Asha", "1000.00");
        Person b = person("Bala", null);
        String key = key();
        List<Object> results = atOnce(12, i -> () -> transfer(a, b, key, "200.00"));

        assertThat(results).allMatch(r -> r instanceof TransactionResult);
        List<TransactionResult> all = results.stream().map(TransactionResult.class::cast).toList();
        assertThat(all).extracting(r -> r.transaction().id()).containsOnly(all.get(0).transaction().id());
        assertThat(all.stream().filter(r -> !r.replayed()).count()).isEqualTo(1);
        assertThat(balance(b)).isEqualByComparingTo("200.00");
        assertThat(count("SELECT COUNT(*) FROM transactions WHERE initiated_by = ? AND type = 'TRANSFER'", a.id())).isEqualTo(1);
    }

    @Test
    void theSameDepositSentManyTimesAtOnceIsAddedOnce() throws Exception {
        Person a = person("Asha", null);
        String key = key();
        atOnce(10, i -> () -> transactions.deposit(a.id(), key, a.account().id(), new MoneyRequest(new BigDecimal("500.00"), null)));
        assertThat(balance(a)).isEqualByComparingTo("500.00");
    }

    @Test
    void aKeyCannotBeReusedForADifferentPayment() {
        Person a = person("Asha", "1000.00");
        Person b = person("Bala", null);
        Person c = person("Chitra", null);
        String key = key();
        transfer(a, b, key, "100.00");

        assertThatThrownBy(() -> transfer(a, b, key, "999.00")).satisfies(is(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> transfer(a, c, key, "100.00")).satisfies(is(HttpStatus.CONFLICT));
        assertThat(transfer(a, b, key, "100.0").replayed()).isTrue(); // same amount written differently
        assertThat(balance(a)).isEqualByComparingTo("900.00");
    }

    @Test
    void oneMoneyRequestCanNeverBePaidTwice() throws Exception {
        Person payer = person("Asha", "5000.00");
        Person requester = person("Bala", null);
        pins.setPin(payer.id(), PIN, PASSWORD);
        Long requestId = pay.requestMoney(requester.id(),
                new RequestMoney(pay.profile(payer.id()).payId(), new BigDecimal("200.00"), "Dinner")).id();

        String firstKey = key();
        List<Object> results = atOnce(6, i -> () -> pay.payRequest(payer.id(), DEVICE, i == 0 ? firstKey : key(), requestId,
                new PayRequestPayment(PIN, null)));

        assertThat(results.stream().filter(r -> r instanceof TransactionResult).count()).isEqualTo(1);
        assertThat(results.stream().filter(r -> r instanceof ApiException e && e.getStatus() == HttpStatus.CONFLICT).count()).isEqualTo(5);
        assertThat(count("SELECT COUNT(*) FROM transactions WHERE initiated_by = ? AND type = 'TRANSFER'", payer.id())).isEqualTo(1);
    }

    @Test
    void aMoneyRequestIsOwedAgainWhenItsPaymentFailsTheCodeCheck() {
        Person payer = person("Asha", "5000.00");
        Person requester = person("Bala", null);
        pins.setPin(payer.id(), PIN, PASSWORD);
        Long requestId = pay.requestMoney(requester.id(),
                new RequestMoney(pay.profile(payer.id()).payId(), new BigDecimal("200.00"), null)).id();
        String key = key();
        // An unknown device and a stranger's request: enough risk points for a one-time code.
        TransactionResult r = pay.payRequest(payer.id(), "someone-elses-phone", key, requestId, new PayRequestPayment(PIN, null));
        assertThat(r.transaction().status()).isEqualTo("PENDING_VERIFICATION");
        assertThat(pay.payRequest(payer.id(), "someone-elses-phone", key, requestId, new PayRequestPayment(PIN, null)).replayed()).isTrue();
        assertThat(requestStatus(requestId)).isEqualTo("PAID");

        for (int i = 0; i < 3; i++) transactions.verifyOtp(payer.id(), r.transaction().id(), wrong(r.demoOtp()));
        assertThat(requestStatus(requestId)).isEqualTo("PENDING");
        assertThat(available(payer)).isEqualByComparingTo("5000.00");
    }

    @Test
    void askingForNewCodesNeverBuysExtraGuesses() {
        Person a = person("Asha", "5000.00");
        Person b = person("Bala", null);
        TransactionResult r = transactions.transfer(a.id(), "someone-elses-phone", key(),
                new TransferRequest(a.account().id(), b.account().accountNumber(), new BigDecimal("500.00"), null, null));
        assertThat(r.transaction().status()).isEqualTo("PENDING_VERIFICATION");
        Long id = r.transaction().id();

        transactions.verifyOtp(a.id(), id, wrong(r.demoOtp()));
        String second = transactions.resendOtp(a.id(), id).demoOtp();
        transactions.verifyOtp(a.id(), id, wrong(second));
        String third = transactions.resendOtp(a.id(), id).demoOtp();
        assertThat(transactions.verifyOtp(a.id(), id, wrong(third)).transaction().status()).isEqualTo("DECLINED");
        assertThat(available(a)).isEqualByComparingTo("5000.00");
    }

    @Test
    void guessingPinsInParallelStillLocksAfterThree() throws Exception {
        Person a = person("Asha", null);
        pins.setPin(a.id(), PIN, PASSWORD);
        List<Object> results = atOnce(12, i -> () -> {
            pins.authorize(a.id(), String.valueOf(5000 + i * 7));
            return "accepted";
        });
        assertThat(withStatus(results, HttpStatus.BAD_REQUEST)).isEqualTo(2); // "2 left", "1 left", then locked
        assertThat(withStatus(results, HttpStatus.LOCKED)).isEqualTo(10);
    }

    @Test
    void guessingPasswordsInParallelStillLocksAfterFive() throws Exception {
        Person a = person("Asha", null);
        List<Object> results = atOnce(12, i -> () -> auth.login(new LoginRequest(a.email(), "Wrong@" + i), CLIENT));
        assertThat(withStatus(results, HttpStatus.UNAUTHORIZED)).isEqualTo(12); // sign-in never says that it is locked
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action = 'LOGIN_FAILED' AND target = ?", "user:" + a.id()))
                .isEqualTo(5); // but only five guesses were answered
        assertThat(count("SELECT COUNT(*) FROM users WHERE id = ? AND locked_until IS NOT NULL", a.id())).isOne();
    }

    // ------------------------------------------------------------------ helpers

    Person person(String name, String openingBalance) {
        String email = name.toLowerCase() + "-" + UUID.randomUUID() + "@test.local";
        Long id = auth.register(new RegisterRequest(name, email, PASSWORD), CLIENT).user().id();
        Person p = new Person(id, email, accounts.listMine(id).get(0));
        if (openingBalance != null) {
            transactions.deposit(id, key(), p.account().id(), new MoneyRequest(new BigDecimal(openingBalance), null));
        }
        return p;
    }

    TransactionResult transfer(Person from, Person to, String key, String amount) {
        return transactions.transfer(from.id(), DEVICE, key, new TransferRequest(from.account().id(),
                to.account().accountNumber(), new BigDecimal(amount), null, "test"));
    }

    BigDecimal balance(Person p) {
        return accounts.getMine(p.id(), p.account().id()).balance();
    }

    BigDecimal available(Person p) {
        return accounts.getMine(p.id(), p.account().id()).availableBalance();
    }

    String requestStatus(Long id) {
        return jdbc.queryForObject("SELECT status FROM payment_requests WHERE id = ?", String.class, id);
    }

    long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    /** Releases every call at the same instant. Each result is the call's value, or the exception it threw. */
    static List<Object> atOnce(int n, IntFunction<Callable<Object>> calls) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(n)) {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                Callable<Object> call = calls.apply(i);
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return call.call();
                    } catch (Exception e) {
                        return e;
                    }
                }));
            }
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> f : futures) results.add(f.get(60, TimeUnit.SECONDS));
            return results;
        }
    }

    static long withStatus(List<Object> results, HttpStatus status) {
        return results.stream().filter(r -> r instanceof ApiException e && e.getStatus() == status).count();
    }

    static org.assertj.core.api.ThrowingConsumer<Throwable> is(HttpStatus status) {
        return e -> assertThat(((ApiException) e).getStatus()).isEqualTo(status);
    }

    static String wrong(String code) {
        return code.equals("000000") ? "111111" : "000000";
    }

    static String key() {
        return UUID.randomUUID().toString();
    }
}
