package com.securepay.service;

import com.securepay.config.BackgroundJobs;
import com.securepay.dto.CaseDtos.CaseStats;
import com.securepay.exception.ApiException;
import com.securepay.fraud.MlClient;
import com.securepay.model.Account;
import com.securepay.model.BankTransaction;
import com.securepay.model.User;
import com.securepay.repository.AccountRepository;
import com.securepay.repository.BankTransactionRepository;
import com.securepay.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** Analyst tools: fraud network graph, ML monitoring and system health. */
@Service
public class InsightService {

    private static final int MAX_NODES = 60;

    public record Node(Long accountId, String accountNumber, String owner, String status, boolean merchant,
                       boolean flagged, int depth) {
    }

    public record Edge(String from, String to, BigDecimal total, int count, boolean flagged) {
    }

    public record Network(String root, int depth, int days, List<Node> nodes, List<Edge> edges, List<String> findings) {
    }

    public record MlStatus(String serviceStatus, boolean enabled, Map<String, Object> model, CaseStats analystFeedback) {
    }

    public record Health(String status, String database, String mlService, Instant schedulerLastRun, long customers,
                         long transactions, long openCases, long openTickets, long heldTransactions, Instant checkedAt) {
    }

    public record AnalystDto(String email, String fullName) {
    }

    private final AccountRepository accounts;
    private final BankTransactionRepository txns;
    private final UserRepository users;
    private final MlClient ml;
    private final FraudCaseService cases;
    private final SupportService support;
    private final BackgroundJobs jobs;
    private final Clock clock;

    public InsightService(AccountRepository accounts, BankTransactionRepository txns, UserRepository users, MlClient ml,
                          FraudCaseService cases, SupportService support, BackgroundJobs jobs, Clock clock) {
        this.jobs = jobs;
        this.accounts = accounts;
        this.txns = txns;
        this.users = users;
        this.ml = ml;
        this.cases = cases;
        this.support = support;
        this.clock = clock;
    }

    /**
     * Breadth-first search over money movements starting from one account. Edges are aggregated per
     * direction; a pair of accounts that sent money both ways is flagged as possible round-tripping.
     */
    @Transactional(readOnly = true)
    public Network network(String accountNumber, int depth, int days) {
        int maxDepth = Math.max(1, Math.min(depth, 3));
        int window = Math.max(1, Math.min(days, 180));
        Account root = accounts.findByAccountNumber(accountNumber.trim().toUpperCase())
                .filter(a -> !a.isSystemAccount())
                .orElseThrow(() -> ApiException.notFound("Account not found"));
        Instant since = clock.instant().minus(Duration.ofDays(window));

        Map<Long, Integer> depthOf = new LinkedHashMap<>();
        Map<Long, Account> byId = new HashMap<>();
        depthOf.put(root.getId(), 0);
        byId.put(root.getId(), root);
        Map<String, Edge> edges = new LinkedHashMap<>();
        Set<Long> flaggedAccounts = new HashSet<>();
        // A transfer between accounts at two different levels is returned by both levels' queries: count it once.
        Set<Long> counted = new HashSet<>();
        Deque<Long> frontier = new ArrayDeque<>(List.of(root.getId()));

        for (int level = 0; level < maxDepth && !frontier.isEmpty(); level++) {
            List<BankTransaction> moves = txns.findMovementsTouching(new ArrayList<>(frontier), since);
            frontier.clear();
            for (BankTransaction t : moves) {
                if (!counted.add(t.getId())) continue;
                Account a = t.getFromAccount();
                Account b = t.getToAccount();
                if (a == null || b == null || a.isSystemAccount() || b.isSystemAccount()) continue;
                boolean risky = t.getRiskLevel() != null && t.getRiskLevel().ordinal() >= 2;
                if (risky) flaggedAccounts.add(a.getId());
                for (Account x : List.of(a, b)) {
                    if (!depthOf.containsKey(x.getId()) && depthOf.size() < MAX_NODES) {
                        depthOf.put(x.getId(), level + 1);
                        byId.put(x.getId(), x);
                        frontier.add(x.getId());
                    }
                }
                if (!depthOf.containsKey(a.getId()) || !depthOf.containsKey(b.getId())) continue;
                if (t.getStatus() != BankTransaction.Status.COMPLETED && !risky) continue;
                String key = a.getAccountNumber() + ">" + b.getAccountNumber();
                Edge e = edges.get(key);
                edges.put(key, new Edge(a.getAccountNumber(), b.getAccountNumber(),
                        (e == null ? BigDecimal.ZERO : e.total()).add(t.getAmount()), (e == null ? 0 : e.count()) + 1,
                        (e != null && e.flagged()) || risky));
            }
        }

        List<String> findings = new ArrayList<>();
        List<Edge> result = new ArrayList<>();
        for (Edge e : edges.values()) {
            boolean roundTrip = edges.containsKey(e.to() + ">" + e.from());
            result.add(roundTrip && !e.flagged() ? new Edge(e.from(), e.to(), e.total(), e.count(), true) : e);
            if (roundTrip && e.from().compareTo(e.to()) < 0) {
                findings.add("Money moved both ways between " + e.from() + " and " + e.to() + " (possible round-tripping)");
            }
        }
        List<Node> nodes = depthOf.entrySet().stream().map(en -> {
            Account a = byId.get(en.getKey());
            boolean flagged = flaggedAccounts.contains(a.getId()) || a.getStatus() == Account.Status.FROZEN;
            return new Node(a.getId(), a.getAccountNumber(), a.getUser() == null ? "SecurePay" : a.getUser().getFullName(),
                    a.getStatus().name(), a.isMerchant(), flagged, en.getValue());
        }).toList();
        long fanOut = result.stream().filter(e -> e.from().equals(root.getAccountNumber())).count();
        long fanIn = result.stream().filter(e -> e.to().equals(root.getAccountNumber())).count();
        if (fanOut >= 5) findings.add(root.getAccountNumber() + " sent money to " + fanOut + " different accounts (fan-out)");
        if (fanIn >= 5) findings.add(root.getAccountNumber() + " received money from " + fanIn + " different accounts (fan-in, possible mule)");
        nodes.stream().filter(n -> n.flagged() && !n.accountNumber().equals(root.getAccountNumber()))
                .forEach(n -> findings.add(n.accountNumber() + " (" + n.owner() + ") is linked to high-risk or frozen activity"));
        if (depthOf.size() >= MAX_NODES) findings.add("Graph truncated at " + MAX_NODES + " accounts");
        return new Network(root.getAccountNumber(), maxDepth, window, nodes, result, findings);
    }

    @Transactional(readOnly = true)
    public MlStatus ml() {
        return new MlStatus(ml.health(), ml.isEnabled(), ml.modelInfo().orElse(null), cases.stats());
    }

    @Transactional(readOnly = true)
    public Health health() {
        String db;
        long customers = 0;
        long transactions = 0;
        long held = 0;
        Instant lastRun = null;
        try {
            lastRun = jobs.lastRun();
            customers = users.countByRole(User.Role.CUSTOMER);
            transactions = txns.count();
            held = txns.countByStatus(BankTransaction.Status.HELD);
            db = "UP";
        } catch (RuntimeException e) {
            db = "DOWN";
        }
        String mlStatus = ml.health();
        String overall = !"UP".equals(db) ? "DOWN" : ("DOWN".equals(mlStatus) || "NO_MODEL".equals(mlStatus)) ? "DEGRADED" : "UP";
        return new Health(overall, db, mlStatus, lastRun, customers, transactions,
                cases.stats().open(), support.openCount(), held, clock.instant());
    }

    @Transactional(readOnly = true)
    public List<AnalystDto> analysts() {
        return users.findByRoleOrderByFullNameAsc(User.Role.ADMIN).stream()
                .map(u -> new AnalystDto(u.getEmail(), u.getFullName())).toList();
    }
}
