package com.securepay.service;

import com.securepay.config.SecurePayProperties;
import com.securepay.model.Account;
import com.securepay.model.BankTransaction;
import com.securepay.repository.AccountRepository;
import com.securepay.repository.BankTransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/** Spending summaries for the customer dashboard, computed from completed transactions. */
@Service
public class AnalyticsService {

    public record CategorySpend(String category, BigDecimal amount) {
    }

    public record DailyFlow(LocalDate date, BigDecimal moneyIn, BigDecimal moneyOut) {
    }

    public record Summary(int days, BigDecimal totalIn, BigDecimal totalOut, List<CategorySpend> byCategory,
                          List<DailyFlow> daily, BigDecimal largestPayment, long transactionCount) {
    }

    public record MonthlyFlow(String month, BigDecimal moneyIn, BigDecimal moneyOut, BigDecimal net) {
    }

    public record HealthFactor(String name, int score, int max, String advice) {
    }

    public record FinancialHealth(int score, String rating, List<HealthFactor> factors) {
    }

    /** Income vs spending for each of the last N calendar months (oldest first). */
    @Transactional(readOnly = true)
    public List<MonthlyFlow> monthly(Long userId, int months) {
        int n = Math.max(1, Math.min(months, 12));
        ZoneId zone = props.zone();
        YearMonth current = YearMonth.now(clock.withZone(zone));
        YearMonth first = current.minusMonths(n - 1L);
        Map<YearMonth, BigDecimal[]> flows = new TreeMap<>();
        for (int i = 0; i < n; i++) flows.put(first.plusMonths(i), new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
        Set<Long> mine = accounts.findByUserIdOrderByIdAsc(userId).stream().map(Account::getId).collect(Collectors.toSet());
        if (!mine.isEmpty()) {
            for (BankTransaction t : txns.findCompletedForAccountsSince(mine, first.atDay(1).atStartOfDay(zone).toInstant())) {
                boolean fromMine = t.getFromAccount() != null && mine.contains(t.getFromAccount().getId());
                boolean toMine = t.getToAccount() != null && mine.contains(t.getToAccount().getId());
                if (fromMine && toMine) continue;
                BigDecimal[] f = flows.get(YearMonth.from(LocalDate.ofInstant(t.getCreatedAt(), zone)));
                if (f == null) continue;
                if (fromMine) f[1] = f[1].add(t.getAmount());
                else f[0] = f[0].add(t.getAmount());
            }
        }
        return flows.entrySet().stream()
                .map(e -> new MonthlyFlow(e.getKey().toString(), e.getValue()[0], e.getValue()[1], e.getValue()[0].subtract(e.getValue()[1])))
                .toList();
    }

    /**
     * A simple, explainable 0-100 score: savings rate (40), spending stability (20), budget discipline (20)
     * and security hygiene (20). Every factor comes with advice.
     */
    @Transactional(readOnly = true)
    public FinancialHealth health(Long userId, List<BudgetService.BudgetDto> budgets, boolean twoFactor, boolean emailVerified) {
        List<MonthlyFlow> last3 = monthly(userId, 3);
        BigDecimal in = last3.stream().map(MonthlyFlow::moneyIn).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal out = last3.stream().map(MonthlyFlow::moneyOut).reduce(BigDecimal.ZERO, BigDecimal::add);
        List<HealthFactor> factors = new ArrayList<>();

        int savings;
        String savingsAdvice;
        if (in.signum() == 0) {
            savings = out.signum() == 0 ? 20 : 10;
            savingsAdvice = "No income recorded in the last 3 months.";
        } else {
            double rate = in.subtract(out).doubleValue() / in.doubleValue();
            savings = (int) Math.round(Math.max(0, Math.min(1, rate / 0.3)) * 40);
            savingsAdvice = rate >= 0.3 ? "Great: you keep " + Math.round(rate * 100) + "% of what comes in."
                    : "You keep " + Math.max(0, Math.round(rate * 100)) + "% of income. Aim for 20-30%.";
        }
        factors.add(new HealthFactor("Savings rate", savings, 40, savingsAdvice));

        double mean = last3.stream().mapToDouble(m -> m.moneyOut().doubleValue()).average().orElse(0);
        double variance = last3.stream().mapToDouble(m -> Math.pow(m.moneyOut().doubleValue() - mean, 2)).average().orElse(0);
        double cv = mean == 0 ? 0 : Math.sqrt(variance) / mean;
        int stability = (int) Math.round(Math.max(0, 1 - cv) * 20);
        factors.add(new HealthFactor("Spending stability", stability, 20,
                cv < 0.3 ? "Your monthly spending is steady." : "Spending swings a lot month to month; a budget can help."));

        int budgetScore;
        String budgetAdvice;
        if (budgets.isEmpty()) {
            budgetScore = 8;
            budgetAdvice = "Set monthly budgets for your main categories.";
        } else {
            long within = budgets.stream().filter(b -> b.percentUsed() <= 100).count();
            budgetScore = (int) Math.round(20.0 * within / budgets.size());
            budgetAdvice = within == budgets.size() ? "You are within every budget this month."
                    : (budgets.size() - within) + " budget(s) are over the limit this month.";
        }
        factors.add(new HealthFactor("Budget discipline", budgetScore, 20, budgetAdvice));

        int security = (twoFactor ? 12 : 0) + (emailVerified ? 8 : 0);
        factors.add(new HealthFactor("Security", security, 20,
                security == 20 ? "Two-step sign-in and a verified email: well protected."
                        : (!twoFactor ? "Turn on two-step sign-in in Security. " : "") + (!emailVerified ? "Verify your email." : "")));

        int total = factors.stream().mapToInt(HealthFactor::score).sum();
        String rating = total >= 80 ? "Excellent" : total >= 60 ? "Good" : total >= 40 ? "Fair" : "Needs attention";
        return new FinancialHealth(total, rating, factors);
    }

    private final AccountRepository accounts;
    private final BankTransactionRepository txns;
    private final SecurePayProperties props;
    private final Clock clock;

    public AnalyticsService(AccountRepository accounts, BankTransactionRepository txns, SecurePayProperties props,
                            Clock clock) {
        this.accounts = accounts;
        this.txns = txns;
        this.props = props;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Summary summary(Long userId, int days) {
        int window = Math.max(1, Math.min(days, 365));
        ZoneId zone = props.zone();
        LocalDate today = LocalDate.now(clock.withZone(zone));
        LocalDate first = today.minusDays(window - 1L);
        Set<Long> mine = accounts.findByUserIdOrderByIdAsc(userId).stream().map(Account::getId).collect(Collectors.toSet());

        // HashMap aggregation by key: one pass over the transactions.
        Map<LocalDate, BigDecimal[]> daily = new TreeMap<>();
        for (LocalDate d = first; !d.isAfter(today); d = d.plusDays(1)) {
            daily.put(d, new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
        }
        Map<String, BigDecimal> byCategory = new HashMap<>();
        BigDecimal totalIn = BigDecimal.ZERO;
        BigDecimal totalOut = BigDecimal.ZERO;
        BigDecimal largest = BigDecimal.ZERO;
        long count = 0;

        if (!mine.isEmpty()) {
            Instant since = first.atStartOfDay(zone).toInstant();
            for (BankTransaction t : txns.findCompletedForAccountsSince(mine, since)) {
                boolean fromMine = t.getFromAccount() != null && mine.contains(t.getFromAccount().getId());
                boolean toMine = t.getToAccount() != null && mine.contains(t.getToAccount().getId());
                if (fromMine && toMine) continue; // moving money between your own accounts is not spending
                count++;
                LocalDate day = LocalDate.ofInstant(t.getCreatedAt(), zone);
                BigDecimal[] flow = daily.get(day);
                if (fromMine) {
                    totalOut = totalOut.add(t.getAmount());
                    byCategory.merge(t.getCategory().name(), t.getAmount(), BigDecimal::add);
                    if (t.getAmount().compareTo(largest) > 0) largest = t.getAmount();
                    if (flow != null) flow[1] = flow[1].add(t.getAmount());
                } else {
                    totalIn = totalIn.add(t.getAmount());
                    if (flow != null) flow[0] = flow[0].add(t.getAmount());
                }
            }
        }

        List<CategorySpend> categories = byCategory.entrySet().stream()
                .map(e -> new CategorySpend(e.getKey(), e.getValue()))
                .sorted(Comparator.comparing(CategorySpend::amount).reversed())
                .toList();
        List<DailyFlow> flows = daily.entrySet().stream()
                .map(e -> new DailyFlow(e.getKey(), e.getValue()[0], e.getValue()[1]))
                .toList();
        return new Summary(window, totalIn, totalOut, categories, flows, largest, count);
    }
}
