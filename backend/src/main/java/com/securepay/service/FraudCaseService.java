package com.securepay.service;

import com.securepay.dto.CaseDtos.*;
import com.securepay.dto.PageDto;
import com.securepay.dto.TransactionDtos.LedgerEntryDto;
import com.securepay.dto.TransactionDtos.RiskDto;
import com.securepay.dto.TransactionDtos.TransactionDetail;
import com.securepay.dto.TransactionDtos.TransactionDto;
import com.securepay.exception.ApiException;
import com.securepay.fraud.RiskModels.RiskResult;
import com.securepay.fraud.RiskModels.RiskSignal;
import com.securepay.model.*;
import com.securepay.model.FraudCase.Priority;
import com.securepay.model.FraudCase.Resolution;
import com.securepay.repository.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Fraud investigation cases. The risk engine opens one for every HELD or DECLINED transaction and customers
 * open one by disputing a transaction. Analysts assign, annotate and resolve them; resolutions feed the
 * false-positive statistics shown on the ML monitoring page.
 */
@Service
public class FraudCaseService {

    private static final Set<FraudCase.Status> OPEN = EnumSet.of(FraudCase.Status.OPEN, FraudCase.Status.INVESTIGATING);
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private final FraudCaseRepository cases;
    private final FraudCaseNoteRepository notes;
    private final UserRepository users;
    private final AccountRepository accounts;
    private final BankTransactionRepository txns;
    private final RiskAssessmentRepository assessments;
    private final LedgerEntryRepository ledgerEntries;
    private final AlertService alerts;
    private final AuditService audit;
    private final SecureRandom random;
    private final Clock clock;

    public FraudCaseService(FraudCaseRepository cases, FraudCaseNoteRepository notes, UserRepository users,
                            AccountRepository accounts, BankTransactionRepository txns,
                            RiskAssessmentRepository assessments, LedgerEntryRepository ledgerEntries,
                            AlertService alerts, AuditService audit, SecureRandom random, Clock clock) {
        this.cases = cases;
        this.notes = notes;
        this.users = users;
        this.accounts = accounts;
        this.txns = txns;
        this.assessments = assessments;
        this.ledgerEntries = ledgerEntries;
        this.alerts = alerts;
        this.audit = audit;
        this.random = random;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ opened automatically

    /** Called inside the transaction pipeline for HELD and DECLINED decisions. */
    public FraudCase openForRiskDecision(BankTransaction t, RiskResult risk) {
        Priority priority = switch (risk.level()) {
            case CRITICAL -> Priority.CRITICAL;
            case HIGH -> Priority.HIGH;
            case MEDIUM -> Priority.MEDIUM;
            case LOW -> Priority.LOW;
        };
        String signals = risk.signals().stream().map(RiskSignal::label).collect(Collectors.joining(", "));
        String action = t.getStatus() == BankTransaction.Status.HELD ? "held for review" : "declined automatically";
        FraudCase c = cases.save(new FraudCase(newNumber(), t, t.getInitiatedBy(), FraudCase.Source.RISK_ENGINE,
                priority, risk.finalScore(), t.getType() + " of " + t.getAmount().toPlainString() + " " + action
                + " (score " + risk.finalScore() + "): " + signals, clock.instant()));
        notes.save(new FraudCaseNote(c, "risk-engine", risk.reasonsText(), clock.instant()));
        audit.log("risk-engine", "CASE_OPENED", c.getCaseNumber(), "txn=" + t.getReference() + " priority=" + priority);
        return c;
    }

    /** A customer reports a transaction as unauthorised or wrong. */
    public FraudCase openForDispute(User customer, BankTransaction t, String description, boolean unauthorized) {
        return cases.findFirstByTransactionIdAndStatusIn(t.getId(), OPEN).map(existing -> {
            notes.save(new FraudCaseNote(existing, customer.getEmail(), "Customer dispute: " + description, clock.instant()));
            if (unauthorized && existing.getPriority().ordinal() < Priority.HIGH.ordinal()) existing.setPriority(Priority.HIGH);
            existing.setUpdatedAt(clock.instant());
            return existing;
        }).orElseGet(() -> {
            FraudCase c = cases.save(new FraudCase(newNumber(), t, customer, FraudCase.Source.CUSTOMER_DISPUTE,
                    unauthorized ? Priority.HIGH : Priority.MEDIUM, t.getRiskScore(),
                    (unauthorized ? "Customer reports unauthorised " : "Customer disputes ") + t.getType().name().toLowerCase()
                            + " " + t.getReference() + " of " + t.getAmount().toPlainString(), clock.instant()));
            notes.save(new FraudCaseNote(c, customer.getEmail(), description, clock.instant()));
            audit.log(customer.getEmail(), "CASE_OPENED", c.getCaseNumber(), "dispute of " + t.getReference());
            return c;
        });
    }

    /**
     * A customer reported another user as a scammer. One open case per reported user collects every report;
     * priority rises with the number of distinct reporters.
     */
    public FraudCase openForPayeeReport(User reporter, User reported, String reason, String details, long totalReports) {
        Priority priority = totalReports >= 3 ? Priority.CRITICAL : totalReports >= 2 ? Priority.HIGH : Priority.MEDIUM;
        String text = reporter.getEmail() + " reported " + reported.getFullName() + " (" + reason + ")"
                + (details == null || details.isBlank() ? "" : ": " + details.trim());
        FraudCase existing = cases.findByCustomerIdOrderByCreatedAtDesc(reported.getId()).stream()
                .filter(c -> c.getSource() == FraudCase.Source.PAYEE_REPORT && c.isOpen())
                .findFirst().orElse(null);
        if (existing != null) {
            existing.setPriority(priority);
            existing.setUpdatedAt(clock.instant());
            notes.save(new FraudCaseNote(existing, reporter.getEmail(), text, clock.instant()));
            return existing;
        }
        FraudCase c = cases.save(new FraudCase(newNumber(), null, reported, FraudCase.Source.PAYEE_REPORT, priority, null,
                "Customers report " + reported.getFullName() + " (" + reported.getPayId() + ") as a possible scammer", clock.instant()));
        notes.save(new FraudCaseNote(c, reporter.getEmail(), text, clock.instant()));
        audit.log(reporter.getEmail(), "CASE_OPENED", c.getCaseNumber(), "payee report against user:" + reported.getId());
        return c;
    }

    /** Keeps the case in step when an analyst approves or rejects a held transaction. */
    public void onHeldTransactionReviewed(BankTransaction t, boolean approved, String reviewer, String note) {
        cases.findFirstByTransactionIdAndStatusIn(t.getId(), OPEN).ifPresent(c -> {
            Resolution r = approved ? Resolution.FALSE_POSITIVE : Resolution.CONFIRMED_FRAUD;
            String text = (approved ? "Transaction approved" : "Transaction rejected") + (note == null || note.isBlank() ? "" : ": " + note.trim());
            c.resolve(r, text, reviewer, clock.instant());
            notes.save(new FraudCaseNote(c, reviewer, text, clock.instant()));
        });
    }

    // ------------------------------------------------------------------ analyst workflow

    @Transactional(readOnly = true)
    public PageDto<CaseDto> queue(String status, int page, int size) {
        Set<FraudCase.Status> statuses = switch (status == null ? "OPEN" : status.toUpperCase()) {
            case "ALL" -> EnumSet.allOf(FraudCase.Status.class);
            case "RESOLVED" -> EnumSet.of(FraudCase.Status.RESOLVED, FraudCase.Status.CLOSED);
            default -> OPEN;
        };
        return PageDto.of(cases.findQueue(statuses, PageRequest.of(page, Math.min(size, 100))), CaseDto::of);
    }

    @Transactional(readOnly = true)
    public CaseDetail detail(Long caseId) {
        FraudCase c = find(caseId);
        TransactionDetail txn = null;
        BankTransaction t = c.getTransaction();
        if (t != null) {
            txn = new TransactionDetail(TransactionDto.of(t, null),
                    assessments.findByTransactionId(t.getId()).map(RiskDto::of).orElse(null),
                    ledgerEntries.findByTransactionIdOrderByIdAsc(t.getId()).stream().map(LedgerEntryDto::of).toList());
        }
        List<CaseDto> others = cases.findByCustomerIdOrderByCreatedAtDesc(c.getCustomer().getId()).stream()
                .filter(x -> !x.getId().equals(c.getId())).limit(10).map(CaseDto::of).toList();
        Set<Long> customerAccounts = accounts.findByUserIdOrderByIdAsc(c.getCustomer().getId()).stream()
                .map(Account::getId).collect(Collectors.toSet());
        List<TransactionDto> recent = customerAccounts.isEmpty() ? List.of()
                : txns.findForAccounts(customerAccounts, PageRequest.of(0, 15)).getContent().stream()
                .map(x -> TransactionDto.of(x, customerAccounts)).toList();
        return new CaseDetail(CaseDto.of(c), txn,
                notes.findByFraudCaseIdOrderByCreatedAtAsc(caseId).stream().map(NoteDto::of).toList(), others, recent);
    }

    @Transactional
    public CaseDto assign(String adminEmail, Long caseId, String analystEmail) {
        FraudCase c = openCase(caseId);
        User analyst = users.findByEmailIgnoreCase(analystEmail.trim())
                .filter(u -> u.getRole() == User.Role.ADMIN)
                .orElseThrow(() -> ApiException.badRequest("Analysts must be administrator users"));
        c.setAssignedTo(analyst.getEmail());
        c.setStatus(FraudCase.Status.INVESTIGATING);
        c.setUpdatedAt(clock.instant());
        notes.save(new FraudCaseNote(c, adminEmail, "Assigned to " + analyst.getFullName(), clock.instant()));
        audit.log(adminEmail, "CASE_ASSIGNED", c.getCaseNumber(), "to " + analyst.getEmail());
        return CaseDto.of(c);
    }

    @Transactional
    public NoteDto addNote(String author, Long caseId, String note) {
        FraudCase c = find(caseId);
        if (c.getStatus() == FraudCase.Status.OPEN) c.setStatus(FraudCase.Status.INVESTIGATING);
        c.setUpdatedAt(clock.instant());
        return NoteDto.of(notes.save(new FraudCaseNote(c, author, note.trim(), clock.instant())));
    }

    @Transactional
    public CaseDto resolve(String adminEmail, Long caseId, ResolveRequest req) {
        FraudCase c = openCase(caseId);
        if (c.getTransaction() != null && c.getTransaction().getStatus() == BankTransaction.Status.HELD) {
            throw ApiException.conflict("Approve or reject the held transaction first; that resolves this case.");
        }
        Instant now = clock.instant();
        c.resolve(req.resolution(), req.note().trim(), adminEmail, now);
        notes.save(new FraudCaseNote(c, adminEmail, "Resolved as " + req.resolution() + ": " + req.note().trim(), now));
        if (Boolean.TRUE.equals(req.freezeAccounts()) && req.resolution() == Resolution.CONFIRMED_FRAUD) {
            accounts.findByUserIdOrderByIdAsc(c.getCustomer().getId()).stream()
                    .filter(a -> a.getStatus() == Account.Status.ACTIVE)
                    .forEach(a -> {
                        a.setStatus(Account.Status.FROZEN);
                        audit.log(adminEmail, "ACCOUNT_STATUS_CHANGED", a.getAccountNumber(),
                                "ACTIVE -> FROZEN, reason: confirmed fraud in " + c.getCaseNumber());
                    });
            alerts.notify(c.getCustomer(), "ACCOUNT_FROZEN", Alert.Severity.CRITICAL,
                    "Your accounts were frozen while we protect you from confirmed fraud (" + c.getCaseNumber()
                            + "). Contact support to restore access.", null);
        }
        if (c.getSource() == FraudCase.Source.CUSTOMER_DISPUTE) {
            alerts.notify(c.getCustomer(), "DISPUTE_RESOLVED", Alert.Severity.INFO,
                    "Your dispute " + c.getCaseNumber() + " was resolved: " + req.note().trim(),
                    c.getTransaction() == null ? null : c.getTransaction().getId());
        }
        audit.log(adminEmail, "CASE_RESOLVED", c.getCaseNumber(), req.resolution() + ": " + req.note().trim());
        return CaseDto.of(c);
    }

    @Transactional
    public CaseDto close(String adminEmail, Long caseId) {
        FraudCase c = find(caseId);
        if (c.getStatus() != FraudCase.Status.RESOLVED) throw ApiException.conflict("Only resolved cases can be closed");
        c.setStatus(FraudCase.Status.CLOSED);
        c.setUpdatedAt(clock.instant());
        audit.log(adminEmail, "CASE_CLOSED", c.getCaseNumber(), null);
        return CaseDto.of(c);
    }

    /** Analyst feedback: how often held/declined transactions turned out to be real fraud. */
    @Transactional(readOnly = true)
    public CaseStats stats() {
        long confirmed = cases.countByResolution(Resolution.CONFIRMED_FRAUD);
        long falsePositive = cases.countByResolution(Resolution.FALSE_POSITIVE);
        Double precision = confirmed + falsePositive == 0 ? null : (double) confirmed / (confirmed + falsePositive);
        return new CaseStats(cases.countByStatusIn(OPEN), confirmed, falsePositive,
                cases.countByResolution(Resolution.CUSTOMER_ERROR), precision);
    }

    @Transactional(readOnly = true)
    public List<CaseDto> forCustomer(Long userId) {
        return cases.findByCustomerIdOrderByCreatedAtDesc(userId).stream()
                .filter(c -> c.getSource() == FraudCase.Source.CUSTOMER_DISPUTE).map(CaseDto::of).toList();
    }

    private FraudCase find(Long id) {
        return cases.findById(id).orElseThrow(() -> ApiException.notFound("Case not found"));
    }

    private FraudCase openCase(Long id) {
        FraudCase c = find(id);
        if (!c.isOpen()) throw ApiException.conflict("Case " + c.getCaseNumber() + " is already " + c.getStatus().name().toLowerCase());
        return c;
    }

    private String newNumber() {
        StringBuilder sb = new StringBuilder("CASE-");
        for (int i = 0; i < 8; i++) sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        return sb.toString();
    }
}
