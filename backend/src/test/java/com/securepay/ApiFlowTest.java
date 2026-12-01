package com.securepay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * End-to-end API tests over HTTP: real security filter chain, JSON (de)serialisation, validation and
 * controllers, from a customer paying someone to an analyst working the resulting fraud case.
 */
@SpringBootTest(properties = {"securepay.scheduler.enabled=false", "securepay.security.login-requests-per-minute=1000",
        TestClockConfig.IN_MEMORY_DB})
@AutoConfigureMockMvc
@Import(TestClockConfig.class)
class ApiFlowTest {

    private static final String PASSWORD = "Test@12345";
    private static final String PIN = "7391";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Value("${securepay.seed.admin-email}") String adminEmail;
    @Value("${securepay.seed.admin-password}") String adminPassword;

    String alice;
    String bob;
    String bobPayId;
    long aliceAccount;

    @BeforeEach
    void setUp() throws Exception {
        alice = register("alice");
        bob = register("bob");
        bobPayId = read(perform(get("/api/pay/profile"), bob)).get("payId").asText();
        perform(put("/api/pay/pin").content(body("{'pin':'%s','password':'%s'}", PIN, PASSWORD)), alice).andExpect(status().isOk());
        aliceAccount = read(perform(get("/api/accounts"), alice)).get(0).get("id").asLong();
        perform(post("/api/accounts/" + aliceAccount + "/deposit").header("Idempotency-Key", key())
                .content(body("{'amount':20000}")), alice).andExpect(status().isOk());
    }

    @Test
    void customerPaysAndSeesItEverywhere() throws Exception {
        perform(get("/api/pay/resolve").param("to", bobPayId), alice)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("bob"))
                .andExpect(jsonPath("$.warningLevel").value("CAUTION"));

        String key = key();
        String pay = body("{'to':'%s','amount':250,'note':'Lunch','pin':'%s'}", bobPayId, PIN);
        JsonNode first = read(perform(post("/api/pay").header("Idempotency-Key", key).content(pay), alice)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transaction.status").value("COMPLETED")));
        // Same key again: replayed, not paid twice.
        perform(post("/api/pay").header("Idempotency-Key", key).content(pay), alice)
                .andExpect(jsonPath("$.replayed").value(true))
                .andExpect(jsonPath("$.transaction.id").value(first.at("/transaction/id").asLong()));

        long txnId = first.at("/transaction/id").asLong();
        perform(get("/api/transactions/" + txnId), alice).andExpect(jsonPath("$.risk.level").value("LOW"));
        perform(get("/api/transactions"), bob).andExpect(jsonPath("$.items[0].direction").value("CREDIT"));
        perform(get("/api/pay/contacts"), alice).andExpect(jsonPath("$[0].name").value("bob"));
        perform(get("/api/analytics/summary"), alice).andExpect(jsonPath("$.totalOut").value(250.0));
        perform(get("/api/analytics/monthly"), alice).andExpect(jsonPath("$", hasSize(6)));
        perform(get("/api/analytics/health"), alice).andExpect(jsonPath("$.score", greaterThan(0)));
        perform(get("/api/alerts/unread-count"), bob).andExpect(status().isOk());
        perform(post("/api/pay/balance").content(body("{'pin':'%s'}", PIN)), alice)
                .andExpect(jsonPath("$[0].balance").value(19750.0));
        perform(get("/api/accounts/" + aliceAccount + "/statement").param("from", "2026-01-01").param("to", "2026-12-31"), alice)
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Lunch")));
    }

    @Test
    void pinIsEnforcedOverHttp() throws Exception {
        String pay = body("{'to':'%s','amount':50,'pin':'0000'}", bobPayId);
        perform(post("/api/pay").header("Idempotency-Key", key()).content(pay), alice)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("Wrong PIN")));
        // Classic transfer endpoint also needs the PIN once one is set.
        String transfer = body("{'fromAccountId':%d,'toAccountNumber':'SP0000000001','amount':10}", aliceAccount);
        perform(post("/api/transactions/transfer").header("Idempotency-Key", key()).content(transfer), alice)
                .andExpect(status().isPreconditionRequired());
        // Bob has no PIN: the payment-app flow asks him to set one.
        perform(post("/api/pay").header("Idempotency-Key", key())
                .content(body("{'to':'alice@securepay','amount':5,'pin':'1111'}")), bob)
                .andExpect(status().isPreconditionRequired());
    }

    @Test
    void requestsBlockingAndReportingOverHttp() throws Exception {
        String alicePayId = read(perform(get("/api/pay/profile"), alice)).get("payId").asText();
        JsonNode req = read(perform(post("/api/pay/requests").content(body("{'from':'%s','amount':120,'note':'Cab'}", alicePayId)), bob)
                .andExpect(status().isCreated()));
        perform(get("/api/pay/requests"), alice).andExpect(jsonPath("$.pendingIncoming").value(1));
        perform(post("/api/pay/requests/" + req.get("id").asLong() + "/decline"), alice)
                .andExpect(jsonPath("$.status").value("DECLINED"));

        long bobId = read(perform(get("/api/auth/me"), bob)).get("id").asLong();
        perform(post("/api/pay/contacts/" + bobId + "/report").content(body("{'reason':'SCAM','details':'fake prize'}")), alice)
                .andExpect(jsonPath("$.totalReports").value(1));
        perform(get("/api/pay/contacts/" + bobId), alice).andExpect(jsonPath("$.contact.blocked").value(true));
        perform(delete("/api/pay/contacts/" + bobId + "/block"), alice).andExpect(status().isNoContent());

        // The analyst sees the report as a fraud case and can work it.
        String admin = login(adminEmail, adminPassword);
        JsonNode cases = read(perform(get("/api/admin/cases").param("status", "OPEN").param("size", "100"), admin));
        long caseId = -1;
        for (JsonNode c : cases.get("items")) if ("PAYEE_REPORT".equals(c.get("source").asText()) && c.get("customerId").asLong() == bobId) caseId = c.get("id").asLong();
        perform(post("/api/admin/cases/" + caseId + "/notes").content(body("{'note':'Checked with the customer'}")), admin).andExpect(status().isOk());
        perform(post("/api/admin/cases/" + caseId + "/resolve")
                .content(body("{'resolution':'CONFIRMED_FRAUD','note':'Confirmed','freezeAccounts':true}")), admin)
                .andExpect(jsonPath("$.status").value("RESOLVED"));
        perform(get("/api/accounts"), bob).andExpect(jsonPath("$[0].status").value("FROZEN"));
    }

    @Test
    void adminPortalEndpointsRespond() throws Exception {
        String admin = login(adminEmail, adminPassword);
        perform(get("/api/admin/stats"), admin).andExpect(jsonPath("$.customers", greaterThan(0)));
        perform(get("/api/admin/health"), admin).andExpect(jsonPath("$.database").value("UP"));
        perform(get("/api/admin/reconciliation"), admin).andExpect(jsonPath("$.balanced").value(true));
        perform(get("/api/admin/rules"), admin).andExpect(jsonPath("$", hasSize(greaterThan(10))));
        perform(get("/api/admin/audit-logs"), admin).andExpect(jsonPath("$.total", greaterThan(0)));
        perform(get("/api/admin/customers"), admin).andExpect(status().isOk());
        perform(get("/api/admin/transactions"), admin).andExpect(status().isOk());
        perform(get("/api/admin/alerts"), admin).andExpect(status().isOk());
        perform(get("/api/admin/tickets"), admin).andExpect(status().isOk());
        perform(get("/api/admin/analysts"), admin).andExpect(jsonPath("$", hasSize(greaterThan(0))));
        perform(get("/api/admin/ml"), admin).andExpect(jsonPath("$.serviceStatus").value("DISABLED"));
        perform(get("/api/admin/cases/stats"), admin).andExpect(status().isOk());
        perform(get("/api/admin/reports/transactions").param("from", "2026-01-01").param("to", "2026-12-31"), admin)
                .andExpect(content().string(startsWith("date,reference")));
        perform(post("/api/admin/simulations/VELOCITY_BURST"), admin).andExpect(jsonPath("$.steps", hasSize(5)));
        // Customers are kept out.
        perform(get("/api/admin/stats"), alice).andExpect(status().isForbidden());
    }

    @Test
    void customerSelfServiceEndpointsRespond() throws Exception {
        perform(post("/api/cards").content(body("{'accountId':%d,'network':'VISA'}", aliceAccount)), alice).andExpect(status().isCreated());
        perform(get("/api/cards"), alice).andExpect(jsonPath("$", hasSize(1)));
        perform(put("/api/budgets").content(body("{'category':'FOOD','monthlyLimit':3000}")), alice).andExpect(status().isOk());
        perform(post("/api/goals").content(body("{'name':'Laptop','targetAmount':50000}")), alice).andExpect(status().isCreated());
        perform(get("/api/accounts/" + aliceAccount + "/limits"), alice).andExpect(jsonPath("$.bankDailyLimit").value(500000.0));
        perform(get("/api/payments/merchants"), alice).andExpect(jsonPath("$", hasSize(greaterThan(5))));
        perform(get("/api/support/faq")).andExpect(status().isOk()); // public
        perform(post("/api/support/assistant").content(body("{'question':'how do limits work?'}")), alice)
                .andExpect(jsonPath("$.matchedFaq").value("limits"));
        perform(get("/api/auth/devices"), alice).andExpect(jsonPath("$", hasSize(greaterThan(0))));
        perform(get("/api/auth/login-history"), alice).andExpect(jsonPath("$.items", hasSize(greaterThan(0))));
        perform(patch("/api/auth/profile").content(body("{'phone':'+91 90000 1%04d'}", Math.abs(alice.hashCode()) % 10000)), alice)
                .andExpect(jsonPath("$.phone", hasLength(10)));
        perform(get("/api/schedules"), alice).andExpect(status().isOk());
        perform(get("/api/beneficiaries"), alice).andExpect(status().isOk());
        perform(get("/api/support/tickets"), alice).andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- helpers

    private ResultActions perform(MockHttpServletRequestBuilder req, String token) throws Exception {
        return mvc.perform(req.header("Authorization", "Bearer " + token).header("X-Device-Id", "api-test-device")
                .contentType(MediaType.APPLICATION_JSON));
    }

    private ResultActions perform(MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(req.contentType(MediaType.APPLICATION_JSON));
    }

    private JsonNode read(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    /** Lets tests write JSON with single quotes for readability. */
    private static String body(String template, Object... args) {
        return String.format(template, args).replace('\'', '"');
    }

    private String register(String name) throws Exception {
        String email = name + "-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
        String response = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Device-Id", "api-test-device")
                        .content(body("{'fullName':'%s','email':'%s','password':'%s'}", name, email, PASSWORD)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("token").asText();
    }

    private String login(String email, String password) throws Exception {
        String response = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Device-Id", "api-test-device")
                        .content(body("{'email':'%s','password':'%s'}", email, password)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("token").asText();
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
