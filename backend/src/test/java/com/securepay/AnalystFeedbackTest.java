package com.securepay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.dto.AccountDtos.AccountDto;
import com.securepay.dto.AccountDtos.MoneyRequest;
import com.securepay.dto.AuthDtos.ClientInfo;
import com.securepay.dto.AuthDtos.LoginRequest;
import com.securepay.dto.AuthDtos.RegisterRequest;
import com.securepay.dto.TransactionDtos.TransactionResult;
import com.securepay.dto.TransactionDtos.TransferRequest;
import com.securepay.service.AccountService;
import com.securepay.service.AuthService;
import com.securepay.service.TransactionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** What analysts decide about held payments becomes training data for the fraud model. */
@SpringBootTest(properties = {"securepay.scheduler.enabled=false", "securepay.security.login-requests-per-minute=1000",
        "spring.datasource.url=jdbc:h2:mem:feedback;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"})
@AutoConfigureMockMvc
@Import(TestClockConfig.class)
class AnalystFeedbackTest {

    /** The order and names in ml-service/training/features.py. */
    private static final String HEADER = "amount,avg_amount,amount_to_avg_ratio,history_count,txn_count_10min,failed_last_hour,"
            + "account_age_days,new_device,new_beneficiary,hour,balance_ratio,type,category,is_fraud";

    @Autowired MockMvc mvc;
    @Autowired AuthService auth;
    @Autowired AccountService accounts;
    @Autowired TransactionService transactions;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    private Long alice;
    private String aliceEmail;
    private AccountDto from;
    private AccountDto to;

    /** A new customer each time: a second large payment by the same one scores higher and would not be held. */
    @BeforeEach
    void newCustomer() {
        aliceEmail = "alice-" + UUID.randomUUID() + "@test.local";
        alice = register(aliceEmail);
        from = accounts.listMine(alice).get(0);
        to = accounts.listMine(register("bob-" + UUID.randomUUID() + "@test.local")).get(0);
        transactions.deposit(alice, key(), from.id(), new MoneyRequest(new BigDecimal("200000.00"), null));
    }

    @Test
    void whatTheModelIsAskedIsStoredWithTheAssessment() throws Exception {
        Long id = held("60000.00").transaction().id();

        JsonNode features = json.readTree(jdbc.queryForObject(
                "SELECT features FROM risk_assessments WHERE transaction_id = ?", String.class, id));

        assertThat(features.get("amount").asDouble()).isEqualTo(60000);
        assertThat(features.get("new_device").asInt()).isOne();
        assertThat(features.get("hour").asInt()).isEqualTo(12); // noon in India, as the rules see it
        assertThat(features.get("type").asText()).isEqualTo("TRANSFER");
        assertThat(features.size()).isEqualTo(13);
    }

    @Test
    void reviewedPaymentsAreExportedWithTheAnalystsAnswerAndWithoutPersonalData() throws Exception {
        transactions.review("analyst@test", held("60000.00").transaction().id(), false, "Customer did not make it");
        transactions.review("analyst@test", held("61000.00").transaction().id(), true, "Customer confirmed");
        held("62000.00"); // nobody has decided yet, so it teaches nothing

        String csv = export(admin()).getContentAsString();

        List<String> lines = csv.lines().toList();
        assertThat(lines.getFirst()).isEqualTo(HEADER);
        assertThat(lines).filteredOn(l -> l.startsWith("60000.0,")).singleElement().asString().endsWith(",1");
        assertThat(lines).filteredOn(l -> l.startsWith("61000.0,")).singleElement().asString().endsWith(",0");
        assertThat(lines).noneMatch(l -> l.startsWith("62000.0,"));
        assertThat(csv).doesNotContain(aliceEmail, from.accountNumber(), to.accountNumber());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action = 'TRAINING_DATA_EXPORTED'", Long.class)).isPositive();
    }

    @Test
    void aLaterCaseCorrectsAnEarlierAnswer() throws Exception {
        Long id = held("63000.00").transaction().id();
        transactions.review("analyst@test", id, true, "Looked fine");
        // The customer disputes it afterwards and it turns out to be fraud.
        jdbc.update("""
                INSERT INTO fraud_cases (case_number, transaction_id, customer_id, source, priority, status, summary, resolution,
                                         created_at, updated_at, resolved_at)
                SELECT 'FC-LATER', transaction_id, customer_id, 'CUSTOMER_DISPUTE', 'HIGH', 'CLOSED', 'disputed', 'CONFIRMED_FRAUD',
                       created_at, updated_at, DATEADD('DAY', 1, resolved_at) FROM fraud_cases WHERE transaction_id = ?""", id);

        assertThat(export(admin()).getContentAsString().lines()).filteredOn(l -> l.startsWith("63000.0,"))
                .singleElement().asString().endsWith(",1");
    }

    @Test
    void customersCannotDownloadIt() throws Exception {
        String token = auth.login(new LoginRequest(aliceEmail, "Test@12345"), client()).token();
        mvc.perform(get("/api/admin/ml/training-data").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
    }

    private org.springframework.mock.web.MockHttpServletResponse export(String token) throws Exception {
        return mvc.perform(get("/api/admin/ml/training-data").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("analyst_feedback.csv")))
                .andReturn().getResponse();
    }

    private String admin() {
        return auth.login(new LoginRequest("admin@securepay.local", "Admin@12345"), client()).token();
    }

    /** Large, to a new recipient, from an unknown device: always held for an analyst. */
    private TransactionResult held(String amount) {
        newCustomer();
        TransactionResult r = transactions.transfer(alice, "device-unknown", key(),
                new TransferRequest(from.id(), to.accountNumber(), new BigDecimal(amount), null, null));
        assertThat(r.transaction().status()).isEqualTo("HELD");
        return r;
    }

    private Long register(String email) {
        return auth.register(new RegisterRequest("Feedback User", email, "Test@12345"), client()).user().id();
    }

    private static ClientInfo client() {
        return new ClientInfo("127.0.0.1", "JUnit", "device-registered");
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
