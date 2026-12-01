package com.securepay.service;

import com.securepay.dto.AccountDtos.MoneyRequest;
import com.securepay.dto.TransactionDtos.TransactionResult;
import com.securepay.dto.TransactionDtos.TransferRequest;
import com.securepay.model.Account;
import com.securepay.model.BankTransaction;
import com.securepay.model.User;
import com.securepay.repository.TrustedDeviceRepository;
import com.securepay.repository.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Fraud simulation lab. Each run creates fresh, clearly labelled synthetic customers ("Sim ...") and pushes
 * scripted payments through the real pipeline, so analysts can see how the engine reacts to known patterns.
 */
@Service
public class SimulationService {

    public enum Scenario { NORMAL_SPENDING, LARGE_NEW_RECIPIENT, VELOCITY_BURST, ACCOUNT_TAKEOVER, ROUND_TRIPPING }

    public record Step(String description, String status, Integer score, String level, List<String> reasons) {
    }

    public record SimulationResult(String scenario, String explanation, List<Step> steps, List<String> accounts) {
    }

    private static final String TRUSTED = "sim-trusted-device";

    private final UserRepository users;
    private final TrustedDeviceRepository devicesRepo;
    private final AccountService accounts;
    private final TransactionService transactions;
    private final AuditService audit;
    private final PasswordEncoder encoder;
    private final TransactionTemplate tx;
    private final Clock clock;

    public SimulationService(UserRepository users, TrustedDeviceRepository devicesRepo, AccountService accounts,
                             TransactionService transactions, AuditService audit, PasswordEncoder encoder,
                             TransactionTemplate tx, Clock clock) {
        this.users = users;
        this.devicesRepo = devicesRepo;
        this.accounts = accounts;
        this.transactions = transactions;
        this.audit = audit;
        this.encoder = encoder;
        this.tx = tx;
        this.clock = clock;
    }

    public SimulationResult run(String adminEmail, Scenario scenario) {
        List<Step> steps = new ArrayList<>();
        Account victim = newCustomer("Sim Sender");
        Account friend = newCustomer("Sim Friend");
        Account stranger = newCustomer("Sim Stranger");
        deposit(victim, "100000.00");
        String explanation;

        switch (scenario) {
            case NORMAL_SPENDING -> {
                explanation = "Small, regular payments to a known friend from a trusted device should sail through.";
                for (String amt : List.of("1200.00", "800.00", "1500.00")) {
                    steps.add(pay(victim, friend, amt, TRUSTED, "Payment of " + amt + " to a friend"));
                }
            }
            case LARGE_NEW_RECIPIENT -> {
                explanation = "After a normal history, a payment 30x larger to a brand-new recipient from an unknown device.";
                history(victim, friend);
                steps.add(pay(victim, stranger, "60000.00", "sim-unknown-device", "60,000 to a never-paid account from a new device"));
            }
            case VELOCITY_BURST -> {
                explanation = "Five quick payments within minutes: velocity and duplicate checks should escalate.";
                for (int i = 1; i <= 5; i++) {
                    steps.add(pay(victim, stranger, "2500.00", TRUSTED, "Rapid payment #" + i));
                }
            }
            case ACCOUNT_TAKEOVER -> {
                explanation = "Password changed, then most of the balance sent to a new account from a new device: classic takeover.";
                history(victim, friend);
                tx.executeWithoutResult(s -> users.findById(victim.getUser().getId()).ifPresent(u -> {
                    u.setPasswordChangedAt(clock.instant());
                }));
                steps.add(new Step("Password changed by someone with the credentials", "DONE", null, null, List.of()));
                steps.add(pay(victim, stranger, "90000.00", "sim-attacker-device", "90,000 to a new account from the attacker's device"));
            }
            case ROUND_TRIPPING -> {
                explanation = "Money sent A -> B -> C and straight back to A within a day, a layering pattern.";
                deposit(friend, "50000.00");
                deposit(stranger, "50000.00");
                // The launderer controls all three accounts, so they pass any OTP step (e.g. at night, when
                // the unusual-hour rule asks for one). Without this the money never moves and no loop forms.
                steps.add(pay(victim, friend, "20000.00", TRUSTED, "A sends 20,000 to B", true));
                steps.add(pay(friend, stranger, "19500.00", TRUSTED, "B forwards 19,500 to C", true));
                steps.add(pay(stranger, victim, "19000.00", TRUSTED, "C returns 19,000 to A", true));
                steps.add(pay(victim, stranger, "18000.00", TRUSTED, "A pays C again (money came back via C)", true));
            }
            default -> throw new IllegalStateException("Unknown scenario");
        }
        audit.log(adminEmail, "SIMULATION_RUN", scenario.name(), steps.size() + " steps");
        return new SimulationResult(scenario.name(), explanation, steps,
                List.of(victim.getAccountNumber(), friend.getAccountNumber(), stranger.getAccountNumber()));
    }

    private void history(Account from, Account to) {
        for (String amt : List.of("1500.00", "2200.00", "1800.00", "2500.00")) {
            pay(from, to, amt, TRUSTED, "history");
        }
    }

    private Step pay(Account from, Account to, String amount, String device, String description) {
        return pay(from, to, amount, device, description, false);
    }

    /** With {@code passOtp}, an OTP step is completed the way the account owner would (needs demo mode for the code). */
    private Step pay(Account from, Account to, String amount, String device, String description, boolean passOtp) {
        Long userId = from.getUser().getId();
        TransactionResult r = transactions.transfer(userId, device, UUID.randomUUID().toString(),
                new TransferRequest(from.getId(), to.getAccountNumber(), new BigDecimal(amount),
                        BankTransaction.Category.TRANSFER, description));
        String status = r.transaction().status();
        if (passOtp && "PENDING_VERIFICATION".equals(status) && r.demoOtp() != null) {
            status = transactions.verifyOtp(userId, r.transaction().id(), r.demoOtp()).transaction().status();
            description += " (owner confirmed the OTP)";
        }
        return new Step(description, status, r.transaction().riskScore(), r.transaction().riskLevel(),
                r.risk() == null ? List.of() : r.risk().reasons());
    }

    private void deposit(Account account, String amount) {
        transactions.deposit(account.getUser().getId(), UUID.randomUUID().toString(), account.getId(),
                new MoneyRequest(new BigDecimal(amount), "Simulation funding"));
    }

    private Account newCustomer(String name) {
        return tx.execute(s -> {
            String id = UUID.randomUUID().toString().substring(0, 8);
            User u = users.save(new User(name + " " + id, "sim-" + id + "@simulation.securepay.local",
                    encoder.encode(UUID.randomUUID() + "Aa1!"), User.Role.CUSTOMER, clock.instant()));
            devicesRepo.save(new com.securepay.model.TrustedDevice(u.getId(), TRUSTED, "Simulation device", true, clock.instant()));
            Account a = accounts.open(u, Account.Type.SAVINGS);
            a.getUser().getFullName(); // initialise while the session is open
            return a;
        });
    }
}
