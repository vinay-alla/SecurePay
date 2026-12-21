package com.securepay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Statements come from the ledger and add up: opening + money in - money out = closing. */
@SpringBootTest(properties = {"securepay.scheduler.enabled=false", "securepay.security.login-requests-per-minute=1000", TestClockConfig.IN_MEMORY_DB})
@AutoConfigureMockMvc
@Import(TestClockConfig.class)
class StatementTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void csvAndPdfStatementsShowOpeningMovementsAndClosingBalance() throws Exception {
        String body = "{\"fullName\":\"Statement User\",\"email\":\"st-" + UUID.randomUUID() + "@test.local\",\"password\":\"Test@12345\"}";
        String token = json.readTree(mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse().getContentAsString()).get("token").asText();
        JsonNode account = json.readTree(mvc.perform(get("/api/accounts").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString()).get(0);
        long id = account.get("id").asLong();
        for (String amount : new String[]{"1000.00", "250.50"}) {
            mvc.perform(post("/api/accounts/" + id + "/deposit").header("Authorization", "Bearer " + token)
                            .header("Idempotency-Key", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"amount\":" + amount + ",\"description\":\"=HYPERLINK(\\\"http://x\\\")\"}"))
                    .andExpect(status().isOk());
        }

        String csv = mvc.perform(get("/api/accounts/" + id + "/statement").param("from", "2026-06-01").param("to", "2026-06-30")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString(".csv")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv).contains("Opening balance (INR),0.00").contains("Closing balance (INR),1250.50")
                .contains(",,1000.00,1000.00");
        assertThat(csv).doesNotContain(",\"=HYPERLINK").contains("\"'=HYPERLINK"); // never runs as a formula

        byte[] pdf = mvc.perform(get("/api/accounts/" + id + "/statement").param("from", "2026-06-01").param("to", "2026-06-30")
                        .param("format", "pdf").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andReturn().getResponse().getContentAsByteArray();
        String text = new String(pdf, StandardCharsets.ISO_8859_1);
        assertThat(text).startsWith("%PDF-1.4").endsWith("%%EOF\n").contains("Closing balance: Rs. 1,250.50");

        mvc.perform(get("/api/accounts/" + id + "/statement").param("from", "2026-06-30").param("to", "2026-06-01")
                .header("Authorization", "Bearer " + token)).andExpect(status().isBadRequest());
    }
}
