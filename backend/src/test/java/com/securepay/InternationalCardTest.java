package com.securepay;

import com.securepay.config.DataSeeder;
import com.securepay.dto.AccountDtos.AccountDto;
import com.securepay.dto.AccountDtos.BillerDto;
import com.securepay.dto.AccountDtos.MoneyRequest;
import com.securepay.dto.AuthDtos.ClientInfo;
import com.securepay.dto.AuthDtos.RegisterRequest;
import com.securepay.dto.TransactionDtos.MerchantPaymentRequest;
import com.securepay.dto.TransactionDtos.TransactionResult;
import com.securepay.service.AccountService;
import com.securepay.service.AuthService;
import com.securepay.service.CardService;
import com.securepay.service.CardService.CardDto;
import com.securepay.service.CardService.CreateCardRequest;
import com.securepay.service.CardService.UpdateCardRequest;
import com.securepay.service.TransactionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The "International use" switch on a virtual card is a rule the server applies, not just a setting it remembers. */
@SpringBootTest(properties = {"securepay.scheduler.enabled=false", TestClockConfig.IN_MEMORY_DB})
@Import(TestClockConfig.class)
class InternationalCardTest {

    @Autowired AuthService auth;
    @Autowired AccountService accounts;
    @Autowired CardService cards;
    @Autowired TransactionService transactions;
    @Autowired DataSeeder seeder;

    Long customer;
    AccountDto account;
    CardDto card;

    @BeforeEach
    void setUp() {
        customer = auth.register(new RegisterRequest("Asha", "intl-" + UUID.randomUUID() + "@test.local", "Test@12345"),
                new ClientInfo("127.0.0.1", "JUnit", "device-registered")).user().id();
        account = accounts.listMine(customer).get(0);
        transactions.deposit(customer, key(), account.id(), new MoneyRequest(new BigDecimal("20000.00"), null));
        card = cards.create(customer, new CreateCardRequest(account.id(), "VISA"));
    }

    @Test
    void aForeignMerchantIsDeclinedWhileInternationalUseIsOff() {
        assertThat(card.internationalEnabled()).isFalse();
        TransactionResult r = pay(foreign(), card.id());
        assertThat(r.transaction().status()).isEqualTo("FAILED");
        assertThat(r.transaction().failureReason()).contains("International payments are turned off").contains(card.last4());
        assertThat(accounts.getMine(customer, account.id()).availableBalance()).isEqualByComparingTo("20000.00");
    }

    @Test
    void turningTheSwitchOnAllowsItAndOffBlocksItAgain() {
        cards.update(customer, card.id(), new UpdateCardRequest(null, true, null, null));
        assertThat(pay(foreign(), card.id()).transaction().status()).isEqualTo("COMPLETED");
        cards.update(customer, card.id(), new UpdateCardRequest(null, false, null, null));
        assertThat(pay(foreign(), card.id()).transaction().status()).isEqualTo("FAILED");
    }

    @Test
    void merchantsInIndiaAreNotAffected() {
        BillerDto domestic = accounts.merchants().stream()
                .filter(m -> !m.international() && !"UTILITIES".equals(m.category())).findFirst().orElseThrow();
        assertThat(domestic.country()).isEqualTo("IN");
        assertThat(pay(domestic, card.id()).transaction().status()).isEqualTo("COMPLETED");
    }

    @Test
    void seedingAgainAddsNothingTwice() {
        int before = accounts.merchants().size();
        seeder.run(null);
        assertThat(accounts.merchants()).hasSize(before);
        assertThat(accounts.merchants().stream().filter(BillerDto::international)).hasSize(1);
    }

    private BillerDto foreign() {
        return accounts.merchants().stream().filter(BillerDto::international).findFirst().orElseThrow();
    }

    private TransactionResult pay(BillerDto merchant, Long cardId) {
        return transactions.payMerchant(customer, "device-registered", key(),
                new MerchantPaymentRequest(merchant.accountNumber(), new BigDecimal("500.00"), null, cardId, null));
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
