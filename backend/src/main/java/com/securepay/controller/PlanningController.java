package com.securepay.controller;

import com.securepay.security.AuthUser;
import com.securepay.service.AnalyticsService;
import com.securepay.service.AuthService;
import com.securepay.service.BudgetService;
import com.securepay.service.BudgetService.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Budgets, savings goals and the deeper analytics endpoints. */
@RestController
@RequestMapping("/api")
public class PlanningController {

    private final BudgetService budgets;
    private final AnalyticsService analytics;
    private final AuthService auth;

    public PlanningController(BudgetService budgets, AnalyticsService analytics, AuthService auth) {
        this.budgets = budgets;
        this.analytics = analytics;
        this.auth = auth;
    }

    @GetMapping("/budgets")
    public List<BudgetDto> budgets(@AuthenticationPrincipal AuthUser user) {
        return budgets.budgets(user.id());
    }

    @PutMapping("/budgets")
    public BudgetDto saveBudget(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody BudgetRequest req) {
        return budgets.saveBudget(user.id(), req);
    }

    @DeleteMapping("/budgets/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteBudget(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        budgets.deleteBudget(user.id(), id);
    }

    @GetMapping("/goals")
    public List<GoalDto> goals(@AuthenticationPrincipal AuthUser user) {
        return budgets.goals(user.id());
    }

    @PostMapping("/goals")
    @ResponseStatus(HttpStatus.CREATED)
    public GoalDto createGoal(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody GoalRequest req) {
        return budgets.createGoal(user.id(), req);
    }

    @PostMapping("/goals/{id}/contributions")
    public GoalDto contribute(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                              @Valid @RequestBody ContributionRequest req) {
        return budgets.contribute(user.id(), id, req.amount());
    }

    @DeleteMapping("/goals/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteGoal(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        budgets.deleteGoal(user.id(), id);
    }

    @GetMapping("/analytics/monthly")
    public List<AnalyticsService.MonthlyFlow> monthly(@AuthenticationPrincipal AuthUser user,
                                                      @RequestParam(defaultValue = "6") int months) {
        return analytics.monthly(user.id(), months);
    }

    @GetMapping("/analytics/health")
    public AnalyticsService.FinancialHealth health(@AuthenticationPrincipal AuthUser user) {
        var me = auth.me(user.id());
        return analytics.health(user.id(), budgets.budgets(user.id()), me.twoFactorEnabled(), me.emailVerified());
    }
}
