package com.securepay;

import com.securepay.dto.AccountDtos.MoneyRequest;
import com.securepay.dto.AuthDtos.ClientInfo;
import com.securepay.dto.AuthDtos.RegisterRequest;
import com.securepay.dto.AuthDtos.UpdateProfileRequest;
import com.securepay.dto.PayDtos.*;
import com.securepay.dto.TransactionDtos.TransactionResult;
import com.securepay.exception.ApiException;
import com.securepay.model.PayeeReport;
import com.securepay.service.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The payment-app layer: Pay IDs, PIN, payee lookup, requests, contacts, blocking and scam reports. */
@SpringBootTest(properties = {"securepay.scheduler.enabled=false", TestClockConfig.IN_MEMORY_DB})
@Import(TestClockConfig.class)
class PaymentAppTest {

    private static final String PASSWORD = "Test@12345";
    private static final String PIN = "7391";
    private static final String DEVICE = "device-registered";

    @Autowired AuthService auth;
    @Autowired PayService pay;
    @Autowired PinService pins;
    @Autowired TransactionService transactions;
    @Autowired AccountService accounts;

    Long alice;
    Long bob;
    String bobPayId;

    @BeforeEach
    void setUp() {
        alice = register("Alice");
        bob = register("Bob");
        bobPayId = pay.profile(bob).payId();
        pins.setPin(alice, PIN, PASSWORD);
        pins.setPin(bob, PIN, PASSWORD);
        Long aliceAcc = accounts.listMine(alice).get(0).id();
        transactions.deposit(alice, key(), aliceAcc, new MoneyRequest(new BigDecimal("20000.00"), null));
    }

    @Test
    void everyNewUserGetsAUniquePayId() {
        String a = pay.profile(alice).payId();
        assertThat(a).endsWith("@securepay");
        assertThat(a).isNotEqualTo(bobPayId);
    }

    @Test
    void payByPayIdAndByPhoneNumber() {
        auth.updateProfile(bob, new UpdateProfileRequest(null, "+91 98765 4" + String.format("%04d", Math.abs(bob.hashCode()) % 10000), null, null));
        String phone = auth.me(bob).phone();

        Payee byId = pay.resolve(alice, bobPayId);
        Payee byPhone = pay.resolve(alice, phone);
        assertThat(byId.userId()).isEqualTo(bob).isEqualTo(byPhone.userId());
        assertThat(byId.newPayee()).isTrue();
        assertThat(byId.warningLevel()).isEqualTo("CAUTION");

        TransactionResult r = pay.pay(alice, DEVICE, key(), new PayRequest(bobPayId, new BigDecimal("250.00"), "Chai", null, null, PIN));
        assertThat(r.transaction().status()).isEqualTo("COMPLETED");
        assertThat(accounts.listMine(bob).get(0).balance()).isEqualByComparingTo("250.00");
        assertThat(pay.contacts(alice)).anyMatch(c -> c.userId().equals(bob) && "SENT".equals(c.lastDirection()));
        assertThat(pay.thread(alice, bob).payments()).hasSize(1);
    }

    @Test
    void wrongPinIsRejectedAndThreeStrikesLockPayments() {
        PayRequest wrong = new PayRequest(bobPayId, new BigDecimal("10.00"), null, null, null, "0000");
        assertThatThrownBy(() -> pay.pay(alice, DEVICE, key(), wrong)).hasMessageContaining("2 attempt(s) left");
        assertThatThrownBy(() -> pay.pay(alice, DEVICE, key(), wrong)).hasMessageContaining("1 attempt(s) left");
        assertThatThrownBy(() -> pay.pay(alice, DEVICE, key(), wrong))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.LOCKED));
        // Even the right PIN is refused while locked.
        assertThatThrownBy(() -> pay.pay(alice, DEVICE, key(), new PayRequest(bobPayId, new BigDecimal("10.00"), null, null, null, PIN)))
                .hasMessageContaining("locked");
        assertThat(accounts.listMine(bob).get(0).balance()).isEqualByComparingTo("0.00");
    }

    @Test
    void rememberedPinNeverLetsAWrongOrOldPinThroughOrSkipsTheLockout() {
        pins.authorize(alice, PIN);   // slow BCrypt check, then remembered
        long start = System.nanoTime();
        pins.authorize(alice, PIN);   // fast path
        assertThat(System.nanoTime() - start).isLessThan(20_000_000L); // well under one BCrypt check
        assertThatThrownBy(() -> pins.authorize(alice, "0000")).hasMessageContaining("2 attempt(s) left");
        pins.authorize(alice, PIN);   // the right PIN still works and resets the counter
        assertThatThrownBy(() -> pins.authorize(alice, "0000")).hasMessageContaining("2 attempt(s) left");
        assertThatThrownBy(() -> pins.authorize(alice, "0000")).hasMessageContaining("1 attempt(s) left");
        assertThatThrownBy(() -> pins.authorize(alice, "0000")).hasMessageContaining("locked");
        assertThatThrownBy(() -> pins.authorize(alice, PIN)).hasMessageContaining("locked"); // cache cannot bypass a lock

        pins.authorize(bob, PIN);     // remembered...
        pins.setPin(bob, "5820", PASSWORD);
        assertThatThrownBy(() -> pins.authorize(bob, PIN)).hasMessageContaining("Wrong PIN"); // old PIN forgotten on change
        pins.authorize(bob, "5820");
    }

    @Test
    void easyPinsAndWrongPasswordsAreRefused() {
        assertThatThrownBy(() -> pins.setPin(alice, "1111", PASSWORD)).hasMessageContaining("too easy");
        assertThatThrownBy(() -> pins.setPin(alice, "123456", PASSWORD)).hasMessageContaining("too easy");
        assertThatThrownBy(() -> pins.setPin(alice, "8264", "Wrong@12345")).hasMessageContaining("password");
    }

    @Test
    void moneyRequestCanBePaidOnceByThePayer() {
        RequestDto req = pay.requestMoney(bob, new RequestMoney(pay.profile(alice).payId(), new BigDecimal("300.00"), "Dinner"));
        RequestsView aliceView = pay.requestsFor(alice);
        assertThat(aliceView.pendingIncoming()).isEqualTo(1);
        assertThat(aliceView.incoming().get(0).direction()).isEqualTo("INCOMING");

        // Only the payer can pay it.
        assertThatThrownBy(() -> pay.payRequest(bob, DEVICE, key(), req.id(), new PayRequestPayment(PIN, null)))
                .hasMessageContaining("not found");

        TransactionResult r = pay.payRequest(alice, DEVICE, key(), req.id(), new PayRequestPayment(PIN, null));
        assertThat(r.risk().reasons()).anyMatch(x -> x.contains("Request from a stranger"));
        assertThat(pay.requestsFor(bob).outgoing().get(0).status()).isEqualTo("PAID");
        assertThatThrownBy(() -> pay.payRequest(alice, DEVICE, key(), req.id(), new PayRequestPayment(PIN, null)))
                .hasMessageContaining("already paid");
    }

    @Test
    void reportedPayeeTriggersWarningsAndExtraRisk() {
        Long carol = register("Carol");
        pay.report(carol, bob, new ReportPayeeRequest(PayeeReport.Reason.SCAM, "Fake prize"));

        Payee payee = pay.resolve(alice, bobPayId);
        assertThat(payee.reportCount()).isEqualTo(1);
        assertThat(payee.warningLevel()).isEqualTo("DANGER");

        TransactionResult r = pay.pay(alice, DEVICE, key(), new PayRequest(bobPayId, new BigDecimal("200.00"), null, null, null, PIN));
        assertThat(r.risk().reasons()).anyMatch(x -> x.contains("Payee reported for fraud"));
        assertThat(r.transaction().status()).isNotEqualTo("COMPLETED"); // 20 new + 35 reported = 55 -> OTP
    }

    @Test
    void blockingStopsRequestsAndPayments() {
        pay.block(alice, bob);
        assertThatThrownBy(() -> pay.requestMoney(bob, new RequestMoney(pay.profile(alice).payId(), new BigDecimal("50.00"), null)))
                .hasMessageContaining("not accepting requests");
        assertThatThrownBy(() -> pay.pay(alice, DEVICE, key(), new PayRequest(bobPayId, new BigDecimal("10.00"), null, null, null, PIN)))
                .hasMessageContaining("blocked");
        pay.unblock(alice, bob);
        assertThat(pay.resolve(alice, bobPayId).blocked()).isFalse();
    }

    @Test
    void everyPaymentNeedsThePin() {
        assertThatThrownBy(() -> pins.authorize(alice, null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.PRECONDITION_REQUIRED));
        pins.authorize(alice, PIN); // no exception
        Long noPin = register("NoPin");
        // A customer without a PIN is asked to set one first; payments are never let through without it.
        assertThatThrownBy(() -> pins.authorize(noPin, null))
                .satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.PRECONDITION_REQUIRED));
    }

    private Long register(String name) {
        String email = name.toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
        return auth.register(new RegisterRequest(name, email, PASSWORD), new ClientInfo("127.0.0.1", "JUnit", DEVICE)).user().id();
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
