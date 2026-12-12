package com.securepay;

import com.securepay.dto.AccountDtos.MoneyRequest;
import com.securepay.dto.AuthDtos.AuthResponse;
import com.securepay.dto.AuthDtos.ClientInfo;
import com.securepay.dto.AuthDtos.RegisterRequest;
import com.securepay.dto.TransactionDtos.TransactionResult;
import com.securepay.dto.TransactionDtos.TransferRequest;
import com.securepay.service.AccountService;
import com.securepay.service.AuthService;
import com.securepay.service.TransactionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The other tests pin the clock to noon, so the unusual-hour rule never fires there. This one runs at 02:30 India
 * time (the bank's zone) and checks that a payment then carries the ODD_HOUR signal and its 10 points.
 */
@SpringBootTest(properties = {"securepay.scheduler.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:securepay-odd-hour;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;"
                + "DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"})
@Import(OddHourRuleTest.NightClock.class)
class OddHourRuleTest {

    private static final String PASSWORD = "Test@12345";
    private static final String DEVICE = "device-registered";

    @TestConfiguration
    static class NightClock {
        @Bean
        @Primary
        Clock nightClock() {
            return Clock.fixed(ZonedDateTime.of(2026, 6, 15, 2, 30, 0, 0, ZoneId.of("Asia/Kolkata")).toInstant(),
                    ZoneOffset.UTC);
        }
    }

    @Autowired AuthService auth;
    @Autowired AccountService accounts;
    @Autowired TransactionService transactions;

    @Test
    void paymentBetweenMidnightAndFiveAmIsFlaggedAsUnusualTime() {
        Long alice = register("Alice");
        Long bob = register("Bob");
        var aliceAcc = accounts.listMine(alice).get(0);
        var bobAcc = accounts.listMine(bob).get(0);
        transactions.deposit(alice, key(), aliceAcc.id(), new MoneyRequest(new BigDecimal("10000.00"), null));

        TransactionResult r = transactions.transfer(alice, DEVICE, key(),
                new TransferRequest(aliceAcc.id(), bobAcc.accountNumber(), new BigDecimal("500.00"), null, "late"));

        assertThat(r.risk().reasons()).anySatisfy(reason -> assertThat(reason).contains("2:00, outside normal hours"));
        // new recipient (20) + unusual time (10) = 30, which asks for a one-time code
        assertThat(r.risk().ruleScore()).isEqualTo(30);
        assertThat(r.transaction().status()).isEqualTo("PENDING_VERIFICATION");
    }

    private Long register(String name) {
        String email = name.toLowerCase() + "-" + UUID.randomUUID() + "@test.local";
        AuthResponse r = auth.register(new RegisterRequest(name, email, PASSWORD),
                new ClientInfo("127.0.0.1", "JUnit", DEVICE));
        return r.user().id();
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
