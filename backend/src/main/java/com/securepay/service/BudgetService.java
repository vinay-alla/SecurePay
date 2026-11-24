package com.securepay.service;

import com.securepay.config.SecurePayProperties;
import com.securepay.exception.ApiException;
import com.securepay.model.*;
import com.securepay.model.BankTransaction.Category;
import com.securepay.repository.*;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/** Monthly category budgets (with 80% / 100% alerts) and savings goals. */
@Service
public class BudgetService {

    public record BudgetRequest(@NotNull Category category,
                                @NotNull @DecimalMin("1.00") @Digits(integer = 15, fraction = 2) BigDecimal monthlyLimit) {
    }

    public record BudgetDto(Long id, String category, BigDecimal monthlyLimit, BigDecimal spent, BigDecimal remaining,
                            int percentUsed) {
    }

    public record GoalRequest(@NotBlank @Size(max = 80) String name,
                              @NotNull @DecimalMin("1.00") @Digits(integer = 15, fraction = 2) BigDecimal targetAmount,
                              LocalDate targetDate) {
    }

    public record ContributionRequest(@NotNull @Digits(integer = 15, fraction = 2) BigDecimal amount) {
    }

    public record GoalDto(Long id, String name, BigDecimal targetAmount, BigDecimal savedAmount, int percent,
                          LocalDate targetDate, BigDecimal monthlyNeeded) {
    }

    private final BudgetRepository budgets;
    private final SavingsGoalRepository goals;
    private final UserRepository users;
    private final AccountRepository accounts;
    private final BankTransactionRepository txns;
    private final AlertService alerts;
    private final SecurePayProperties props;
    private final Clock clock;

    public BudgetService(BudgetRepository budgets, SavingsGoalRepository goals, UserRepository users,
                         AccountRepository accounts, BankTransactionRepository txns, AlertService alerts,
                         SecurePayProperties props, Clock clock) {
        this.budgets = budgets;
        this.goals = goals;
        this.users = users;
        this.accounts = accounts;
        this.txns = txns;
        this.alerts = alerts;
        this.props = props;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ budgets

    @Transactional(readOnly = true)
    public List<BudgetDto> budgets(Long userId) {
        Map<Category, BigDecimal> spent = spentThisMonth(userId);
        return budgets.findByUserIdOrderByCategoryAsc(userId).stream().map(b -> toDto(b, spent)).toList();
    }

    @Transactional
    public BudgetDto saveBudget(Long userId, BudgetRequest req) {
        User user = user(userId);
        Budget b = budgets.findByUserIdAndCategory(userId, req.category())
                .orElseGet(() -> budgets.save(new Budget(user, req.category(), req.monthlyLimit(), clock.instant())));
        b.setMonthlyLimit(req.monthlyLimit());
        return toDto(b, spentThisMonth(userId));
    }

    @Transactional
    public void deleteBudget(Long userId, Long budgetId) {
        Budget b = budgets.findById(budgetId).filter(x -> x.getUser().getId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Budget not found"));
        budgets.delete(b);
    }

    /** Called after an outgoing payment completes. Alerts once when a budget crosses 80% and once at 100%. */
    public void afterSpend(BankTransaction t) {
        User user = t.getInitiatedBy();
        if (user.getRole() != User.Role.CUSTOMER) return;
        budgets.findByUserIdAndCategory(user.getId(), t.getCategory()).ifPresent(b -> {
            BigDecimal after = spentThisMonth(user.getId()).getOrDefault(t.getCategory(), BigDecimal.ZERO);
            BigDecimal before = after.subtract(t.getAmount());
            BigDecimal limit = b.getMonthlyLimit();
            BigDecimal warn = limit.multiply(new BigDecimal("0.8"));
            String name = t.getCategory().name().toLowerCase();
            if (before.compareTo(limit) < 0 && after.compareTo(limit) >= 0) {
                alerts.notify(user, "BUDGET_EXCEEDED", Alert.Severity.WARNING,
                        "You have spent " + after.toPlainString() + " on " + name + " this month, over your budget of "
                                + limit.toPlainString() + ".", t.getId());
            } else if (before.compareTo(warn) < 0 && after.compareTo(warn) >= 0) {
                alerts.notify(user, "BUDGET_80", Alert.Severity.INFO,
                        "You have used 80% of your " + name + " budget for this month.", t.getId());
            }
        });
    }

    private Map<Category, BigDecimal> spentThisMonth(Long userId) {
        ZoneId zone = props.zone();
        Instant start = LocalDate.now(clock.withZone(zone)).withDayOfMonth(1).atStartOfDay(zone).toInstant();
        Set<Long> mine = accounts.findByUserIdOrderByIdAsc(userId).stream().map(Account::getId).collect(Collectors.toSet());
        Map<Category, BigDecimal> spent = new EnumMap<>(Category.class);
        if (mine.isEmpty()) return spent;
        for (BankTransaction t : txns.findCompletedForAccountsSince(mine, start)) {
            boolean out = t.getFromAccount() != null && mine.contains(t.getFromAccount().getId());
            boolean toOwn = t.getToAccount() != null && mine.contains(t.getToAccount().getId());
            if (out && !toOwn && t.getType() != BankTransaction.Type.REVERSAL) {
                spent.merge(t.getCategory(), t.getAmount(), BigDecimal::add);
            }
        }
        return spent;
    }

    private static BudgetDto toDto(Budget b, Map<Category, BigDecimal> spent) {
        BigDecimal used = spent.getOrDefault(b.getCategory(), BigDecimal.ZERO);
        int pct = b.getMonthlyLimit().signum() == 0 ? 0
                : used.multiply(BigDecimal.valueOf(100)).divide(b.getMonthlyLimit(), 0, RoundingMode.HALF_UP).intValue();
        return new BudgetDto(b.getId(), b.getCategory().name(), b.getMonthlyLimit(), used,
                b.getMonthlyLimit().subtract(used).max(BigDecimal.ZERO), pct);
    }

    // ------------------------------------------------------------------ savings goals

    @Transactional(readOnly = true)
    public List<GoalDto> goals(Long userId) {
        return goals.findByUserIdOrderByCreatedAtAsc(userId).stream().map(this::toDto).toList();
    }

    @Transactional
    public GoalDto createGoal(Long userId, GoalRequest req) {
        if (goals.findByUserIdOrderByCreatedAtAsc(userId).size() >= 10) throw ApiException.badRequest("You can track up to 10 goals");
        LocalDate today = LocalDate.now(clock.withZone(props.zone()));
        if (req.targetDate() != null && !req.targetDate().isAfter(today)) {
            throw ApiException.badRequest("The target date must be in the future");
        }
        return toDto(goals.save(new SavingsGoal(user(userId), req.name().trim(), req.targetAmount(), req.targetDate(),
                clock.instant())));
    }

    /** Records money set aside (positive) or taken back (negative). The balance cannot go below zero. */
    @Transactional
    public GoalDto contribute(Long userId, Long goalId, BigDecimal amount) {
        SavingsGoal g = goal(userId, goalId);
        BigDecimal next = g.getSavedAmount().add(amount);
        if (amount.signum() == 0) throw ApiException.badRequest("Enter a non-zero amount");
        if (next.signum() < 0) throw ApiException.badRequest("You cannot withdraw more than you have saved for this goal");
        g.setSavedAmount(next);
        if (g.getSavedAmount().compareTo(g.getTargetAmount()) >= 0 && next.subtract(amount).compareTo(g.getTargetAmount()) < 0) {
            alerts.notify(g.getUser(), "GOAL_REACHED", Alert.Severity.INFO, "Congratulations! You reached your goal \"" + g.getName() + "\".", null);
        }
        return toDto(g);
    }

    @Transactional
    public void deleteGoal(Long userId, Long goalId) {
        goals.delete(goal(userId, goalId));
    }

    private GoalDto toDto(SavingsGoal g) {
        int pct = g.getSavedAmount().multiply(BigDecimal.valueOf(100))
                .divide(g.getTargetAmount(), 0, RoundingMode.HALF_UP).min(BigDecimal.valueOf(100)).intValue();
        BigDecimal monthly = null;
        if (g.getTargetDate() != null) {
            LocalDate today = LocalDate.now(clock.withZone(props.zone()));
            long months = Math.max(1, Period.between(today, g.getTargetDate()).toTotalMonths());
            monthly = g.getTargetAmount().subtract(g.getSavedAmount()).max(BigDecimal.ZERO)
                    .divide(BigDecimal.valueOf(months), 2, RoundingMode.HALF_UP);
        }
        return new GoalDto(g.getId(), g.getName(), g.getTargetAmount(), g.getSavedAmount(), pct, g.getTargetDate(), monthly);
    }

    private SavingsGoal goal(Long userId, Long goalId) {
        return goals.findById(goalId).filter(x -> x.getUser().getId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Goal not found"));
    }

    private User user(Long userId) {
        return users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
    }
}
