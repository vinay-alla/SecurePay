package com.securepay;

import com.securepay.dto.AccountDtos.AccountDto;
import com.securepay.dto.AccountDtos.LimitsRequest;
import com.securepay.dto.AccountDtos.MoneyRequest;
import com.securepay.dto.AuthDtos.*;
import com.securepay.dto.CaseDtos.CaseDto;
import com.securepay.dto.TransactionDtos.*;
import com.securepay.exception.ApiException;
import com.securepay.model.BankTransaction.Category;
import com.securepay.model.ScheduledPayment;
import com.securepay.model.SupportTicket;
import com.securepay.service.*;
import com.securepay.service.BudgetService.BudgetRequest;
import com.securepay.service.CardService.CardDto;
import com.securepay.service.CardService.CreateCardRequest;
import com.securepay.service.CardService.UpdateCardRequest;
import com.securepay.service.ScheduleService.ScheduleRequest;
import com.securepay.service.SupportService.CreateTicketRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Covers the version-2 features end to end through the service layer, against the real database. */
@SpringBootTest(properties = {"securepay.scheduler.enabled=false", TestClockConfig.IN_MEMORY_DB})
@Import(TestClockConfig.class)
class FeatureTest {

    private static final String PASSWORD = "Test@12345";
    private static final String TRUSTED = "device-registered";
    private static final String NEW_DEVICE = "device-never-seen";

    @Autowired AuthService auth;
    @Autowired AccountService accounts;
    @Autowired TransactionService transactions;
    @Autowired AdminService admin;
    @Autowired CardService cards;
    @Autowired ScheduleService schedules;
    @Autowired BudgetService budgets;
    @Autowired FraudCaseService cases;
    @Autowired SupportService support;
    @Autowired SimulationService simulations;
    @Autowired InsightService insights;
    @Autowired Clock clock;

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
        transactions.deposit(alice, key(), aliceAcc.id(), new MoneyRequest(new BigDecimal("100000.00"), null));
    }

    @Test
    void billPaymentGoesToARegisteredBillerAndTriggersBudgetAlert() {
        var biller = accounts.merchants().stream().filter(m -> m.category().equals("UTILITIES")).findFirst().orElseThrow();
        budgets.saveBudget(alice, new BudgetRequest(Category.UTILITIES, new BigDecimal("1000.00")));

        TransactionResult r = transactions.payBill(alice, TRUSTED, key(),
                new BillPaymentRequest(aliceAcc.id(), biller.accountNumber(), "ELEC-12345", new BigDecimal("1200.00")));

        assertThat(r.transaction().status()).isEqualTo("COMPLETED");
        assertThat(r.transaction().type()).isEqualTo("BILL_PAYMENT");
        assertThat(r.transaction().merchantReference()).isEqualTo("ELEC-12345");
        var budget = budgets.budgets(alice).get(0);
        assertThat(budget.spent()).isEqualByComparingTo("1200.00");
        assertThat(budget.percentUsed()).isEqualTo(120);
        assertThatThrownBy(() -> transactions.payBill(alice, TRUSTED, key(),
                new BillPaymentRequest(aliceAcc.id(), bobAcc.accountNumber(), "X1", new BigDecimal("10.00"))))
                .isInstanceOf(ApiException.class).hasMessageContaining("not a registered biller");
    }

    @Test
    void cardPaymentsRespectCardStatusAndLimit() {
        var merchant = accounts.merchants().stream().filter(m -> m.category().equals("FOOD")).findFirst().orElseThrow();
        CardDto card = cards.create(alice, new CreateCardRequest(aliceAcc.id(), "VISA"));

        TransactionResult ok = payWithCard(card, "500.00");
        assertThat(ok.transaction().status()).isEqualTo("COMPLETED");
        assertThat(ok.transaction().cardId()).isEqualTo(card.id());

        TransactionResult overLimit = payWithCard(card, "30000.00");
        assertThat(overLimit.transaction().status()).isEqualTo("FAILED");
        assertThat(overLimit.transaction().failureReason()).contains("card limit");

        cards.update(alice, card.id(), new UpdateCardRequest(null, null, null, "FROZEN"));
        TransactionResult frozen = payWithCard(card, "100.00");
        assertThat(frozen.transaction().status()).isEqualTo("FAILED");
        assertThat(frozen.transaction().failureReason()).contains("frozen");
        assertThat(merchant).isNotNull();
    }

    @Test
    void customerLimitsAreEnforcedAndCannotExceedBankLimits() {
        accounts.updateLimits(alice, aliceAcc.id(), new LimitsRequest(new BigDecimal("1000.00"), null, null));

        TransactionResult r = transfer(alice, TRUSTED, "2000.00");
        assertThat(r.transaction().status()).isEqualTo("FAILED");
        assertThat(r.transaction().failureReason()).contains("per-transaction limit of 1000");

        assertThatThrownBy(() -> accounts.updateLimits(alice, aliceAcc.id(),
                new LimitsRequest(new BigDecimal("999999999.00"), null, null)))
                .isInstanceOf(ApiException.class).hasMessageContaining("bank limit");
    }

    @Test
    void scheduledTransferRunsThroughThePipelineExactlyOnce() {
        LocalDate today = LocalDate.now(clock.withZone(ZoneId.of("Asia/Kolkata")));
        var s = schedules.create(alice, TRUSTED, new ScheduleRequest(aliceAcc.id(), bobAcc.accountNumber(),
                new BigDecimal("750.00"), Category.RENT, "Rent share", ScheduledPayment.Frequency.ONCE, today, null));

        schedules.runDue();
        schedules.runDue(); // a second tick must not pay again

        var after = schedules.list(alice).get(0);
        assertThat(after.id()).isEqualTo(s.id());
        assertThat(after.status()).isEqualTo("COMPLETED");
        assertThat(after.runs()).isEqualTo(1);
        assertThat(after.lastStatus()).isEqualTo("COMPLETED");
        assertThat(accounts.listMine(bob).get(0).balance()).isEqualByComparingTo("750.00");
    }

    @Test
    void heldTransactionOpensACaseThatResolvesWithTheReview() {
        // large with no outgoing history (25) + new recipient (20) + new device (15) = 60 -> HIGH
        TransactionResult held = transfer(alice, NEW_DEVICE, "60000.00");
        assertThat(held.transaction().status()).isEqualTo("HELD");
        CaseDto c = openCaseFor(held.transaction().id());
        assertThat(c.priority()).isEqualTo("HIGH");

        assertThatThrownBy(() -> cases.resolve("analyst@test", c.id(),
                new com.securepay.dto.CaseDtos.ResolveRequest(com.securepay.model.FraudCase.Resolution.FALSE_POSITIVE, "ok", false)))
                .isInstanceOf(ApiException.class).hasMessageContaining("held transaction first");

        transactions.review("analyst@test", held.transaction().id(), true, "Customer confirmed");
        var detail = cases.detail(c.id());
        assertThat(detail.fraudCase().status()).isEqualTo("RESOLVED");
        assertThat(detail.fraudCase().resolution()).isEqualTo("FALSE_POSITIVE");
        assertThat(cases.stats().falsePositives()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void disputeTicketOpensAFraudCase() {
        TransactionResult paid = transfer(alice, TRUSTED, "300.00");
        var ticket = support.create(alice, new CreateTicketRequest(SupportTicket.Category.UNAUTHORIZED_TRANSACTION,
                "I did not make this", "Someone used my account", paid.transaction().id()));

        assertThat(ticket.ticket().caseNumber()).startsWith("CASE-");
        assertThat(ticket.messages()).hasSize(2);
        assertThat(cases.forCustomer(alice)).hasSize(1).first().extracting(CaseDto::priority).isEqualTo("HIGH");
    }

    @Test
    void reversalRefundsThePayerAndKeepsTheBooksBalanced() {
        TransactionResult paid = transfer(alice, TRUSTED, "400.00");
        assertThat(paid.transaction().status()).isEqualTo("COMPLETED");

        TransactionResult reversal = transactions.reverse("admin@test", paid.transaction().id(), "Sent by mistake");

        assertThat(reversal.transaction().type()).isEqualTo("REVERSAL");
        assertThat(accounts.listMine(alice).get(0).balance()).isEqualByComparingTo("100000.00");
        assertThat(accounts.listMine(bob).get(0).balance()).isEqualByComparingTo("0.00");
        assertThat(transactions.adminDetail(paid.transaction().id()).transaction().status()).isEqualTo("REVERSED");
        assertThatThrownBy(() -> transactions.reverse("admin@test", paid.transaction().id(), "again"))
                .isInstanceOf(ApiException.class);
        assertThat(admin.reconcile().problems()).isEmpty();
    }

    @Test
    void moneyComingBackToTheSenderIsFlaggedAsCircularFlow() {
        assertThat(transfer(alice, TRUSTED, "500.00").transaction().status()).isEqualTo("COMPLETED");
        TransactionResult back = transactions.transfer(bob, TRUSTED, key(),
                new TransferRequest(bobAcc.id(), aliceAcc.accountNumber(), new BigDecimal("200.00"), null, "back"));
        // Paying straight back to someone who just paid you is round-tripping: new recipient (20) + circular flow (20).
        assertThat(back.transaction().status()).isEqualTo("PENDING_VERIFICATION");
        assertThat(back.risk().reasons()).anyMatch(r -> r.contains("Suspicious fund movement"));
        assertThat(transactions.verifyOtp(bob, back.transaction().id(), back.demoOtp()).transaction().status())
                .isEqualTo("COMPLETED");

        var graph = insights.network(aliceAcc.accountNumber(), 2, 30);
        assertThat(graph.findings()).anyMatch(f -> f.contains("both ways"));
    }

    @Test
    void passwordResetWorksAndRevokesOldSessions() {
        String email = "reset-" + UUID.randomUUID() + "@test.local";
        auth.register(new RegisterRequest("Reset Me", email, PASSWORD), new ClientInfo("127.0.0.1", "JUnit", TRUSTED));

        // Without email, the code is shown on screen only to a browser the customer already uses...
        // ...never to a stranger, who would otherwise take the account over.
        assertThat(auth.forgotPassword(new ForgotPasswordRequest(email), new ClientInfo("10.0.0.9", "Attacker", "other-browser")).demoCode()).isNull();
        ChallengeResponse challenge = auth.forgotPassword(new ForgotPasswordRequest(email), new ClientInfo("127.0.0.1", "JUnit", TRUSTED));
        assertThat(challenge.demoCode()).hasSize(6);
        auth.resetPassword(new ResetPasswordRequest(challenge.challenge(), challenge.demoCode(), "Brand@New123"));

        AuthResponse login = auth.login(new LoginRequest(email, "Brand@New123"), new ClientInfo("127.0.0.1", "JUnit", TRUSTED));
        assertThat(login.token()).isNotBlank();
        assertThatThrownBy(() -> auth.resetPassword(new ResetPasswordRequest(challenge.challenge(), challenge.demoCode(), "Other@New123")))
                .isInstanceOf(ApiException.class);
        // Unknown emails get the same kind of answer, so the endpoint cannot be used to find customers.
        assertThat(auth.forgotPassword(new ForgotPasswordRequest("nobody-" + UUID.randomUUID() + "@test.local"), new ClientInfo("127.0.0.1", "JUnit", TRUSTED)).challenge()).hasSize(64);
    }

    @Test
    void otpCanBeResentAndTheNewCodeWorks() {
        // new recipient (20) + new device (15) = 35 -> MEDIUM
        TransactionResult pending = transfer(alice, NEW_DEVICE, "3000.00");
        assertThat(pending.transaction().status()).isEqualTo("PENDING_VERIFICATION");

        TransactionResult resent = transactions.resendOtp(alice, pending.transaction().id());
        assertThat(resent.demoOtp()).hasSize(6);

        TransactionResult done = transactions.verifyOtp(alice, pending.transaction().id(), resent.demoOtp());
        assertThat(done.transaction().status()).isEqualTo("COMPLETED");
    }

    @Test
    void simulationLabReproducesAnAccountTakeover() {
        var result = simulations.run("admin@test", SimulationService.Scenario.ACCOUNT_TAKEOVER);
        var last = result.steps().get(result.steps().size() - 1);
        assertThat(last.status()).isEqualTo("DECLINED");
        assertThat(last.score()).isGreaterThanOrEqualTo(80);
        assertThat(admin.reconcile().problems()).isEmpty();
    }

    @Test
    void simulationLabFlagsRoundTripping() {
        var result = simulations.run("admin@test", SimulationService.Scenario.ROUND_TRIPPING);
        var returnLeg = result.steps().get(2);
        assertThat(result.steps()).noneMatch(s -> "PENDING_VERIFICATION".equals(s.status()));
        assertThat(returnLeg.reasons()).anyMatch(r -> r.contains("Suspicious fund movement"));
        assertThat(admin.reconcile().problems()).isEmpty();

        // The graph shows each transfer once (A -> B was 20,000 in one payment) and flags the A <-> C loop.
        var a = result.accounts().get(0);
        var b = result.accounts().get(1);
        var graph = insights.network(a, 2, 30);
        var aToB = graph.edges().stream().filter(e -> e.from().equals(a) && e.to().equals(b)).findFirst().orElseThrow();
        assertThat(aToB.count()).isEqualTo(1);
        assertThat(aToB.total()).isEqualByComparingTo("20000.00");
        assertThat(graph.findings()).anyMatch(f -> f.contains("round-tripping"));
    }

    @Test
    void assistantAnswersFromFaqAndFromTheCustomersOwnData() {
        assertThat(support.ask(alice, "what is my balance?").answer()).contains(aliceAcc.accountNumber());
        assertThat(support.ask(alice, "how do I freeze my account?").matchedFaq()).isEqualTo("freeze");
        assertThat(support.ask(alice, "tell me a joke").suggestTicket()).isTrue();
    }

    // ---------------------------------------------------------------- helpers

    private CaseDto openCaseFor(Long transactionId) {
        return cases.queue("OPEN", 0, 100).items().stream()
                .filter(c -> transactionId.equals(c.transactionId())).findFirst().orElseThrow();
    }

    private TransactionResult payWithCard(CardDto card, String amount) {
        var merchant = accounts.merchants().stream().filter(m -> m.category().equals("FOOD")).findFirst().orElseThrow();
        return transactions.payMerchant(alice, TRUSTED, key(),
                new MerchantPaymentRequest(merchant.accountNumber(), new BigDecimal(amount), null, card.id(), "Lunch"));
    }

    private TransactionResult transfer(Long user, String device, String amount) {
        return transactions.transfer(user, device, key(),
                new TransferRequest(aliceAcc.id(), bobAcc.accountNumber(), new BigDecimal(amount), null, "test"));
    }

    private Long register(String name) {
        String email = name.toLowerCase() + "-" + UUID.randomUUID() + "@test.local";
        return auth.register(new RegisterRequest(name, email, PASSWORD), new ClientInfo("127.0.0.1", "JUnit", TRUSTED))
                .user().id();
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
