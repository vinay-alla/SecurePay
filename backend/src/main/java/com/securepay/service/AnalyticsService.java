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
