package com.securepay.service;

import com.securepay.dto.PageDto;
import com.securepay.exception.ApiException;
import com.securepay.model.*;
import com.securepay.repository.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Support tickets, transaction disputes and the banking FAQ assistant.
 *
 * The assistant is deliberately rule-based: it matches the question against a curated FAQ and can look up the
 * customer's own balances and recent risk decisions. It explains things; it can never move money or change
 * settings.
 */
@Service
public class SupportService {

    public record CreateTicketRequest(@NotNull SupportTicket.Category category,
                                      @NotBlank @Size(max = 160) String subject,
                                      @NotBlank @Size(max = 4000) String message,
                                      Long transactionId) {
    }

    public record MessageRequest(@NotBlank @Size(max = 4000) String body) {
    }

    public record AskRequest(@NotBlank @Size(max = 500) String question) {
    }

    public record MessageDto(Long id, String authorType, String authorName, String body, Instant createdAt) {
        static MessageDto of(TicketMessage m) {
            return new MessageDto(m.getId(), m.getAuthorType().name(), m.getAuthorName(), m.getBody(), m.getCreatedAt());
        }
    }

    public record TicketDto(Long id, String ticketNumber, String category, String subject, String status,
                            Long transactionId, String transactionReference, String caseNumber,
                            String customerName, String customerEmail, Instant createdAt, Instant updatedAt) {
        static TicketDto of(SupportTicket t) {
            return new TicketDto(t.getId(), t.getTicketNumber(), t.getCategory().name(), t.getSubject(), t.getStatus().name(),
                    t.getTransaction() == null ? null : t.getTransaction().getId(),
                    t.getTransaction() == null ? null : t.getTransaction().getReference(),
                    t.getFraudCase() == null ? null : t.getFraudCase().getCaseNumber(),
                    t.getUser().getFullName(), t.getUser().getEmail(), t.getCreatedAt(), t.getUpdatedAt());
        }
    }

    public record TicketDetail(TicketDto ticket, List<MessageDto> messages) {
    }

    public record Faq(String id, String question, String answer, List<String> keywords) {
    }

    public record AssistantAnswer(String answer, List<String> suggestions, boolean suggestTicket, String matchedFaq) {
    }

    private static final List<Faq> FAQS = List.of(
            new Faq("risk-score", "What is a risk score?",
                    "Every payment gets a score from 0 to 100. Below 30 it is approved, 30-59 needs a one-time code, "
                            + "60-79 is held for our fraud team, and 80 or more is declined. The transaction details page lists every reason that added points.",
                    List.of("risk", "score", "points", "why", "flagged")),
            new Faq("otp", "Why was I asked for a code?",
                    "We ask for a one-time code when a payment looks a little unusual, for example a new recipient, a new device or a bigger amount than normal. "
                            + "The money is reserved while you verify. Codes last 5 minutes; you can request a new one from the transaction page.",
                    List.of("otp", "code", "verify", "verification", "sms")),
            new Faq("held", "My payment is on hold. What happens now?",
                    "A held payment is reviewed by a fraud analyst, usually quickly. The amount is reserved in your account until they approve it "
                            + "(the money is sent) or reject it (the money is released back to you). You will get a notification either way.",
                    List.of("hold", "held", "pending", "review", "waiting")),
            new Faq("declined", "Why was my payment declined?",
                    "Payments are declined when several strong warning signs appear together, such as a large amount to a new recipient from a new device "
                            + "soon after a password change. Nothing left your account. If it was you, try again from a trusted device or raise a ticket.",
                    List.of("declined", "decline", "rejected", "blocked", "failed")),
            new Faq("freeze", "How do I freeze my account?",
                    "Open Accounts and choose Emergency freeze. Outgoing payments stop immediately; incoming money still arrives. "
                            + "Only our support team can unfreeze it, after confirming your identity. You can also freeze individual cards on the Cards page.",
                    List.of("freeze", "frozen", "lock", "stolen", "hacked", "block")),
            new Faq("unauthorized", "I see a transaction I did not make",
                    "Freeze your account first, then open the transaction and choose Report a problem, or raise a ticket with the category "
                            + "'Unauthorised transaction'. A fraud case is opened automatically and an analyst will investigate.",
                    List.of("unauthorized", "unauthorised", "didn't", "not me", "fraud", "scam", "dispute")),
            new Faq("limits", "How do transaction limits work?",
                    "The bank allows up to 2,00,000 per transaction, 5,00,000 per day and 20,00,000 per month. You can set lower limits for each account "
                            + "in Accounts > Limits. Limits are checked by the server and cannot be bypassed.",
                    List.of("limit", "limits", "maximum", "daily", "monthly")),
            new Faq("devices", "What is a trusted device?",
                    "The first browser you register on is trusted. A new browser becomes trusted after you complete a one-time code on it, "
                            + "or when you trust it in Security. Payments from untrusted devices get extra risk points.",
                    List.of("device", "browser", "trusted", "phone", "laptop")),
            new Faq("2fa", "How do I turn on two-step sign-in?",
                    "Go to Security and switch on two-step verification. After that, every sign-in asks for a one-time code as well as your password.",
                    List.of("2fa", "two-step", "two factor", "two-factor", "login", "sign in", "signin")),
            new Faq("password", "I forgot my password",
                    "Use 'Forgot password' on the sign-in page. We send a 6-digit code valid for 15 minutes. Resetting signs you out on every device.",
                    List.of("password", "forgot", "reset", "locked out")),
            new Faq("schedule", "Can I schedule or repeat payments?",
                    "Yes. Open Scheduled payments to set a one-off future transfer or a daily, weekly or monthly one. Each run goes through the same "
                            + "security checks, and you can pause or cancel at any time.",
                    List.of("schedule", "scheduled", "recurring", "repeat", "standing", "monthly payment", "autopay")),
            new Faq("cards", "How do virtual cards work?",
                    "Create a virtual card on the Cards page, linked to one of your accounts. You can freeze it, turn online or international use on and off, "
                            + "and set a per-payment limit.",
                    List.of("card", "cards", "debit", "virtual card")),
            new Faq("budget", "How do budgets and goals work?",
                    "Set a monthly budget per spending category in Budgets; we notify you at 80% and 100%. Savings goals track progress towards a target amount.",
                    List.of("budget", "budgets", "goal", "goals", "saving", "savings")),
            new Faq("money", "Is this real money?",
                    "No. SecurePay is a simulation. Every rupee is virtual, so you can safely explore how banking security works.",
                    List.of("real", "money", "virtual", "simulation", "safe")));

    private final SupportTicketRepository tickets;
    private final TicketMessageRepository messages;
    private final UserRepository users;
    private final AccountRepository accounts;
    private final BankTransactionRepository txns;
    private final RiskAssessmentRepository assessments;
    private final TransactionService transactions;
    private final FraudCaseService fraudCases;
    private final AlertService alerts;
    private final AuditService audit;
    private final SecureRandom random;
    private final Clock clock;

    public SupportService(SupportTicketRepository tickets, TicketMessageRepository messages, UserRepository users,
                          AccountRepository accounts, BankTransactionRepository txns, RiskAssessmentRepository assessments,
                          TransactionService transactions, FraudCaseService fraudCases, AlertService alerts,
                          AuditService audit, SecureRandom random, Clock clock) {
        this.tickets = tickets;
        this.messages = messages;
        this.users = users;
        this.accounts = accounts;
        this.txns = txns;
        this.assessments = assessments;
        this.transactions = transactions;
        this.fraudCases = fraudCases;
        this.alerts = alerts;
        this.audit = audit;
        this.random = random;
        this.clock = clock;
    }

    public List<Faq> faqs() {
        return FAQS;
    }

    // ------------------------------------------------------------------ customer tickets

    @Transactional
    public TicketDetail create(Long userId, CreateTicketRequest req) {
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        boolean dispute = req.category() == SupportTicket.Category.DISPUTE
                || req.category() == SupportTicket.Category.UNAUTHORIZED_TRANSACTION;
        BankTransaction txn = null;
        if (req.transactionId() != null) {
            txn = transactions.involvingCustomer(userId, req.transactionId());
        } else if (dispute) {
            throw ApiException.badRequest("Choose the transaction you want to dispute");
        }
        Instant now = clock.instant();
        SupportTicket ticket = tickets.save(new SupportTicket(newNumber(), user, req.category(), req.subject().trim(), txn, now));
        messages.save(new TicketMessage(ticket, TicketMessage.AuthorType.CUSTOMER, user.getFullName(), req.message().trim(), now));

        String reply;
        if (dispute && txn != null) {
            FraudCase c = fraudCases.openForDispute(user, txn, req.message().trim(),
                    req.category() == SupportTicket.Category.UNAUTHORIZED_TRANSACTION);
            ticket.setFraudCase(c);
            reply = "We opened fraud case " + c.getCaseNumber() + " for transaction " + txn.getReference()
                    + ". An analyst will review it and reply here. If you have not already, freeze your account from the Accounts page to stop further payments.";
        } else if (req.category() == SupportTicket.Category.FREEZE_REQUEST) {
            reply = "For your safety you can freeze any account instantly from Accounts > Emergency freeze, and any card from Cards. "
                    + "An agent will also review this ticket.";
        } else {
            reply = "Thanks, we have received your request. An agent usually replies within one business day.";
        }
        messages.save(new TicketMessage(ticket, TicketMessage.AuthorType.SYSTEM, "SecurePay", reply, now));
        audit.log(user.getEmail(), "TICKET_CREATED", ticket.getTicketNumber(), req.category().name());
        return detail(ticket);
    }

    @Transactional(readOnly = true)
    public List<TicketDto> mine(Long userId) {
        return tickets.findByUserIdOrderByUpdatedAtDesc(userId).stream().map(TicketDto::of).toList();
    }

    @Transactional(readOnly = true)
    public TicketDetail mineDetail(Long userId, Long ticketId) {
        return detail(owned(userId, ticketId));
    }

    @Transactional
    public TicketDetail customerReply(Long userId, Long ticketId, String body) {
        SupportTicket t = owned(userId, ticketId);
        if (t.getStatus() == SupportTicket.Status.CLOSED) throw ApiException.conflict("This ticket is closed. Open a new one.");
        messages.save(new TicketMessage(t, TicketMessage.AuthorType.CUSTOMER, t.getUser().getFullName(), body.trim(), clock.instant()));
        if (t.getStatus() == SupportTicket.Status.RESOLVED) t.setStatus(SupportTicket.Status.OPEN);
        t.setUpdatedAt(clock.instant());
        return detail(t);
    }

    @Transactional
    public TicketDetail customerClose(Long userId, Long ticketId) {
        SupportTicket t = owned(userId, ticketId);
        t.setStatus(SupportTicket.Status.CLOSED);
        t.setUpdatedAt(clock.instant());
        return detail(t);
    }

    // ------------------------------------------------------------------ agents (admins)

    @Transactional(readOnly = true)
    public PageDto<TicketDto> queue(boolean openOnly, int page, int size) {
        Set<SupportTicket.Status> statuses = openOnly
                ? EnumSet.of(SupportTicket.Status.OPEN, SupportTicket.Status.IN_PROGRESS)
                : EnumSet.allOf(SupportTicket.Status.class);
        return PageDto.of(tickets.findByStatusInOrderByUpdatedAtDesc(statuses, PageRequest.of(page, Math.min(size, 100))),
                TicketDto::of);
    }

    @Transactional(readOnly = true)
    public TicketDetail agentDetail(Long ticketId) {
        return detail(find(ticketId));
    }

    @Transactional
    public TicketDetail agentReply(String agentEmail, Long ticketId, String body, SupportTicket.Status status) {
        SupportTicket t = find(ticketId);
        Instant now = clock.instant();
        if (body != null && !body.isBlank()) {
            messages.save(new TicketMessage(t, TicketMessage.AuthorType.AGENT, "SecurePay Support", body.trim(), now));
            alerts.notify(t.getUser(), "SUPPORT_REPLY", Alert.Severity.INFO,
                    "Support replied to your ticket " + t.getTicketNumber() + ": " + abbreviate(body.trim(), 200), null);
        }
        t.setStatus(status != null ? status : SupportTicket.Status.IN_PROGRESS);
        t.setUpdatedAt(now);
        audit.log(agentEmail, "TICKET_UPDATED", t.getTicketNumber(), "status=" + t.getStatus());
        return detail(t);
    }

    @Transactional(readOnly = true)
    public long openCount() {
        return tickets.countByStatusIn(EnumSet.of(SupportTicket.Status.OPEN, SupportTicket.Status.IN_PROGRESS));
    }

    // ------------------------------------------------------------------ assistant

    @Transactional(readOnly = true)
    public AssistantAnswer ask(Long userId, String question) {
        String q = question.toLowerCase(Locale.ROOT);

        // Personal questions answered from the customer's own data.
        if (containsAny(q, "my balance", "how much money", "balance")) {
            List<Account> mine = accounts.findByUserIdOrderByIdAsc(userId);
            if (!mine.isEmpty()) {
                String lines = mine.stream().map(a -> a.getAccountNumber() + " (" + a.getType().name().toLowerCase() + "): "
                        + a.getAvailableBalance().toPlainString() + " available"
                        + (a.getHeldBalance().signum() > 0 ? ", " + a.getHeldBalance().toPlainString() + " reserved" : ""))
                        .collect(Collectors.joining("; "));
                return new AssistantAnswer("Your balances: " + lines + ".", List.of("Why is some money reserved?", "How do limits work?"),
                        false, null);
            }
        }
        if (containsAny(q, "last", "latest", "recent") && containsAny(q, "declined", "held", "blocked", "flagged", "why")) {
            Set<Long> ids = accounts.findByUserIdOrderByIdAsc(userId).stream().map(Account::getId).collect(Collectors.toSet());
            if (!ids.isEmpty()) {
                Optional<BankTransaction> flagged = txns.findForAccounts(ids, PageRequest.of(0, 50)).getContent().stream()
                        .filter(t -> t.getInitiatedBy().getId().equals(userId))
                        .filter(t -> t.getRiskLevel() != null && t.getRiskLevel() != RiskLevel.LOW)
                        .findFirst();
                if (flagged.isPresent()) {
                    BankTransaction t = flagged.get();
                    String reasons = assessments.findByTransactionId(t.getId())
                            .map(r -> r.getReasons().replace("\n", "; ")).orElse("no details recorded");
                    return new AssistantAnswer("Your most recent flagged transaction is " + t.getReference() + " ("
                            + t.getAmount().toPlainString() + ", status " + t.getStatus() + ", risk score " + t.getRiskScore()
                            + "). Reasons: " + reasons + ".", List.of("What happens to held payments?", "I see a transaction I did not make"),
                            false, null);
                }
                return new AssistantAnswer("None of your recent payments were flagged as risky.", List.of("What is a risk score?"), false, null);
            }
        }

        // FAQ matching by keyword overlap.
        Faq best = null;
        int bestScore = 0;
        for (Faq f : FAQS) {
            int score = 0;
            for (String k : f.keywords()) if (q.contains(k)) score += k.contains(" ") ? 3 : 2;
            for (String w : f.question().toLowerCase(Locale.ROOT).split("\\W+")) if (w.length() > 3 && q.contains(w)) score++;
            if (score > bestScore) {
                bestScore = score;
                best = f;
            }
        }
        if (best != null && bestScore >= 2) {
            Faq chosen = best;
            List<String> related = FAQS.stream().filter(f -> f != chosen).map(Faq::question).limit(3).toList();
            return new AssistantAnswer(chosen.answer(), related, false, chosen.id());
        }
        return new AssistantAnswer("I am not sure about that one. I can explain risk scores, codes, held or declined payments, limits, "
                + "cards, schedules and budgets, or check your balance. For anything else, raise a support ticket and a person will help.",
                List.of("What is a risk score?", "My payment is on hold. What happens now?", "What is my balance?"), true, null);
    }

    // ------------------------------------------------------------------ helpers

    private TicketDetail detail(SupportTicket t) {
        return new TicketDetail(TicketDto.of(t),
                messages.findByTicketIdOrderByCreatedAtAsc(t.getId()).stream().map(MessageDto::of).toList());
    }

    private SupportTicket owned(Long userId, Long ticketId) {
        return tickets.findById(ticketId).filter(t -> t.getUser().getId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Ticket not found"));
    }

    private SupportTicket find(Long ticketId) {
        return tickets.findById(ticketId).orElseThrow(() -> ApiException.notFound("Ticket not found"));
    }

    private String newNumber() {
        return "TKT-" + String.format("%08d", random.nextInt(100_000_000));
    }

    private static boolean containsAny(String text, String... needles) {
        for (String n : needles) if (text.contains(n)) return true;
        return false;
    }

    private static String abbreviate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }
}
