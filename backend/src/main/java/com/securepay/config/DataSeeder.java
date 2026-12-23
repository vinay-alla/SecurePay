package com.securepay.config;

import com.securepay.ledger.LedgerService;
import com.securepay.model.*;
import com.securepay.model.BankTransaction.Category;
import com.securepay.model.BankTransaction.Type;
import com.securepay.repository.AccountRepository;
import com.securepay.repository.BankTransactionRepository;
import com.securepay.repository.TrustedDeviceRepository;
import com.securepay.repository.UserRepository;
import com.securepay.service.AccountService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Creates the system cash account (always) and, when securepay.seed.enabled=true, an admin user and two demo
 * customers with a few weeks of normal spending history so the behavioural checks have a baseline.
 * Demo credentials come from configuration (see application.yml / .env.example).
 */
@Component
public class DataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);
    public static final String SYSTEM_ACCOUNT_NUMBER = "SP0000000000";
    public static final String ANALYST_EMAIL = "analyst@securepay.local";

    private final UserRepository users;
    private final AccountRepository accounts;
    private final BankTransactionRepository txns;
    private final TrustedDeviceRepository devices;
    private final AccountService accountService;
    private final LedgerService ledger;
    private final PasswordEncoder encoder;
    private final SecurePayProperties props;
    private final Clock clock;

    private final com.securepay.service.PayService payService;
    private final com.securepay.repository.PayeeReportRepository payeeReports;
    private final com.securepay.repository.PaymentRequestRepository paymentRequests;
    private final com.securepay.service.FraudCaseService fraudCases;
    private final com.securepay.security.FieldCipher cipher;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public DataSeeder(UserRepository users, AccountRepository accounts, BankTransactionRepository txns,
                      TrustedDeviceRepository devices, AccountService accountService, LedgerService ledger,
                      PasswordEncoder encoder, SecurePayProperties props, Clock clock,
                      com.securepay.service.PayService payService,
                      com.securepay.repository.PayeeReportRepository payeeReports,
                      com.securepay.repository.PaymentRequestRepository paymentRequests,
                      com.securepay.service.FraudCaseService fraudCases,
                      com.securepay.security.FieldCipher cipher,
                      org.springframework.jdbc.core.JdbcTemplate jdbc) {
        this.cipher = cipher;
        this.fraudCases = fraudCases;
        this.payService = payService;
        this.payeeReports = payeeReports;
        this.paymentRequests = paymentRequests;
        this.users = users;
        this.accounts = accounts;
        this.txns = txns;
        this.devices = devices;
        this.accountService = accountService;
        this.ledger = ledger;
        this.encoder = encoder;
        this.props = props;
        this.clock = clock;
        this.jdbc = jdbc;
    }

    /** Two servers starting together on an empty database: the second waits here, then finds everything in place. */
    private void oneServerAtATime() {
        boolean postgres = Boolean.TRUE.equals(jdbc.execute((java.sql.Connection c) ->
                "PostgreSQL".equals(c.getMetaData().getDatabaseProductName())));
        if (postgres) jdbc.query("SELECT pg_advisory_xact_lock(7239001)", rs -> { }); // released when this transaction ends
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        oneServerAtATime();
        Instant now = clock.instant();
        Account cash = accounts.findFirstBySystemAccountTrue().orElseGet(() ->
                accounts.save(new Account(SYSTEM_ACCOUNT_NUMBER, null, Account.Type.SYSTEM, true, now)));

        // Verified merchants and billers are part of the bank's directory, so they exist even without demo data.
        // Each is looked up by name, so one added in a later version also reaches databases seeded before it.
        String[][] merchants = {
                {"PowerGrid Electricity", "UTILITIES", "IN"}, {"AquaCity Water Board", "UTILITIES", "IN"},
                {"Skyline Mobile & Broadband", "UTILITIES", "IN"}, {"CityGas Supply", "UTILITIES", "IN"},
                {"FreshMart Groceries", "FOOD", "IN"}, {"QuickBite Restaurants", "FOOD", "IN"},
                {"StyleHub Fashion", "SHOPPING", "IN"}, {"GadgetZone Electronics", "SHOPPING", "IN"},
                {"MetroRide Transit", "TRANSPORT", "IN"}, {"CineMax Theatres", "ENTERTAINMENT", "IN"},
                {"CarePlus Pharmacy", "HEALTHCARE", "IN"}, {"BrightPath Academy", "EDUCATION", "IN"},
                {"Thames Books London", "SHOPPING", "GB"}};
        for (String[] m : merchants) {
            String email = m[0].toLowerCase().replaceAll("[^a-z]+", "-").replaceAll("(^-|-$)", "") + "@merchants.securepay.local";
            if (users.existsByEmailIgnoreCase(email)) continue;
            User owner = users.save(new User(m[0], email, encoder.encode(UUID.randomUUID() + "Aa1!"), User.Role.CUSTOMER, now));
            accountService.open(owner, Account.Type.CURRENT).makeMerchant(m[1], m[2]);
        }

        var seed = props.seed();
        if (seed.enabled() && !users.existsByEmailIgnoreCase(seed.adminEmail())) {
            seedDemo(seed, cash, now);
        }
        // Everyone (including merchants and users from older versions) gets a Pay ID.
        users.findByPayIdIsNull().forEach(payService::assignPayId);
    }

    private void seedDemo(SecurePayProperties.Seed seed, Account cash, Instant now) {
        users.save(new User("SecurePay Admin", seed.adminEmail().toLowerCase(), encoder.encode(seed.adminPassword()),
                User.Role.ADMIN, now));
        // A second analyst so cases can be assigned. Same seeded password as the admin (local demo only).
        users.save(new User("Priya Analyst", ANALYST_EMAIL, encoder.encode(seed.adminPassword()),
                User.Role.ADMIN, now));

        User demo = users.save(new User("Demo Customer", seed.demoEmail().toLowerCase(),
                encoder.encode(seed.demoPassword()), User.Role.CUSTOMER, now.minus(Duration.ofDays(120))));
        demo.setEmailVerified(true);
        User ravi = users.save(new User("Ravi Kumar", "ravi@securepay.local",
                encoder.encode(UUID.randomUUID() + "Aa1!"), User.Role.CUSTOMER, now.minus(Duration.ofDays(200))));
        User meera = users.save(new User("Meera Shop", "meera@securepay.local",
                encoder.encode(UUID.randomUUID() + "Aa1!"), User.Role.CUSTOMER, now.minus(Duration.ofDays(300))));

        Account demoSavings = accountService.open(demo, Account.Type.SAVINGS);
        Account demoCurrent = accountService.open(demo, Account.Type.CURRENT);
        Account raviAcc = accountService.open(ravi, Account.Type.SAVINGS);
        Account meeraAcc = accountService.open(meera, Account.Type.CURRENT);

        // Opening balances.
        move(demo, cash, demoSavings, "60000.00", Type.DEPOSIT, Category.SALARY, "Salary", 40);
        move(demo, cash, demoCurrent, "15000.00", Type.DEPOSIT, Category.OTHER, "Opening deposit", 40);
        move(ravi, cash, raviAcc, "25000.00", Type.DEPOSIT, Category.SALARY, "Salary", 60);
        move(meera, cash, meeraAcc, "40000.00", Type.DEPOSIT, Category.OTHER, "Opening deposit", 90);

        // Four weeks of ordinary spending (roughly Rs 500 - 3,000) so "normal" is well defined.
        String[][] history = {
                {"1200.00", "FOOD", "Groceries"}, {"2500.00", "UTILITIES", "Electricity bill"},
                {"800.00", "TRANSPORT", "Metro card"}, {"1500.00", "SHOPPING", "Clothes"},
                {"650.00", "ENTERTAINMENT", "Movie"}, {"3000.00", "EDUCATION", "Course fee"},
                {"900.00", "FOOD", "Restaurant"}, {"1800.00", "HEALTHCARE", "Pharmacy"},
                {"2200.00", "SHOPPING", "Electronics accessory"}, {"700.00", "TRANSPORT", "Cab rides"},
                {"1100.00", "FOOD", "Groceries"}, {"2000.00", "TRANSFER", "Split rent share"}};
        for (int i = 0; i < history.length; i++) {
            Account to = i % 3 == 0 ? raviAcc : meeraAcc;
            move(demo, demoSavings, to, history[i][0], Type.TRANSFER, Category.valueOf(history[i][1]), history[i][2],
                    30 - i * 2);
        }
        devices.save(new TrustedDevice(demo.getId(), "seed-device", "Seeded device", true, now));

        // Payment-app identity for the demo people: phone numbers and the demo PIN (test values from config).
        demo.setPhone("9876500001", cipher);
        ravi.setPhone("9876500002", cipher);
        meera.setPhone("9876500003", cipher);
        demo.setPinHash(encoder.encode(seed.demoPin()));
        List.of(demo, ravi, meera).forEach(payService::assignPayId);

        // A scam persona so the fraud warnings can be seen without setting anything up:
        // reported by two customers, and it has sent the demo customer a fake "prize" money request.
        User scammer = users.save(new User("Lucky Prize Desk", "lucky.prize@securepay.local",
                encoder.encode(UUID.randomUUID() + "Aa1!"), User.Role.CUSTOMER, now.minus(Duration.ofDays(3))));
        accountService.open(scammer, Account.Type.SAVINGS);
        payService.assignPayId(scammer);
        payeeReports.save(new PayeeReport(ravi.getId(), scammer.getId(), PayeeReport.Reason.SCAM,
                "Asked for a processing fee to release a prize", now.minus(Duration.ofDays(2))));
        payeeReports.save(new PayeeReport(meera.getId(), scammer.getId(), PayeeReport.Reason.IMPERSONATION,
                "Pretended to be bank support", now.minus(Duration.ofDays(1))));
        // Same path as a real report, so the admin portal has a payee-report case to investigate.
        fraudCases.openForPayeeReport(ravi, scammer, "SCAM", "Asked for a processing fee to release a prize", 1);
        fraudCases.openForPayeeReport(meera, scammer, "IMPERSONATION", "Pretended to be bank support", 2);
        paymentRequests.save(new PaymentRequest(scammer, demo, new BigDecimal("499.00"),
                "Processing fee to claim your Rs 25,000 prize", now.minus(Duration.ofHours(2)), now.plus(Duration.ofDays(5))));
        paymentRequests.save(new PaymentRequest(ravi, demo, new BigDecimal("350.00"),
                "Movie tickets", now.minus(Duration.ofHours(5)), now.plus(Duration.ofDays(6))));

        log.info("Seeded demo data: admin {} and customer {} (passwords and PIN from configuration)",
                seed.adminEmail(), seed.demoEmail());
    }

    private void move(User initiator, Account from, Account to, String amount, Type type, Category category,
                      String description, int daysAgo) {
        Instant at = clock.instant().minus(Duration.ofDays(daysAgo)).minus(Duration.ofHours(6));
        BankTransaction t = new BankTransaction("SEED" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase(),
                initiator, from, to, new BigDecimal(amount), type, category, description, "seed-device", at);
        t.setRiskScore(0);
        t.setRiskLevel(RiskLevel.LOW);
        txns.save(t);
        ledger.post(t, from, to, at);
        t.complete(at);
    }
}
