package com.securepay.controller;

import com.securepay.dto.CaseDtos.*;
import com.securepay.dto.PageDto;
import com.securepay.dto.TransactionDtos.ReverseRequest;
import com.securepay.dto.TransactionDtos.TransactionResult;
import com.securepay.model.SupportTicket;
import com.securepay.security.AuthUser;
import com.securepay.service.FraudCaseService;
import com.securepay.service.InsightService;
import com.securepay.service.InsightService.*;
import com.securepay.service.SimulationService;
import com.securepay.service.SupportService;
import com.securepay.service.SupportService.TicketDetail;
import com.securepay.service.SupportService.TicketDto;
import com.securepay.service.TrainingDataService;
import com.securepay.service.TransactionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** Fraud cases, support desk, reversals, reports, network graph, ML monitoring, health and simulations. */
@RestController
@RequestMapping("/api/admin")
public class AdminOpsController {

    public record AgentReplyRequest(@Size(max = 4000) String body, SupportTicket.Status status) {
    }

    private final FraudCaseService cases;
    private final SupportService support;
    private final TransactionService transactions;
    private final InsightService insights;
    private final SimulationService simulations;
    private final TrainingDataService trainingData;

    public AdminOpsController(FraudCaseService cases, SupportService support, TransactionService transactions,
                              InsightService insights, SimulationService simulations,
                              TrainingDataService trainingData) {
        this.trainingData = trainingData;
        this.cases = cases;
        this.support = support;
        this.transactions = transactions;
        this.insights = insights;
        this.simulations = simulations;
    }

    // ---- fraud cases
    @GetMapping("/cases")
    public PageDto<CaseDto> cases(@RequestParam(defaultValue = "OPEN") String status,
                                  @RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "25") int size) {
        return cases.queue(status, page, size);
    }

    @GetMapping("/cases/stats")
    public CaseStats caseStats() {
        return cases.stats();
    }

    @GetMapping("/cases/{id}")
    public CaseDetail caseDetail(@PathVariable Long id) {
        return cases.detail(id);
    }

    @PostMapping("/cases/{id}/assign")
    public CaseDto assign(@AuthenticationPrincipal AuthUser user, @PathVariable Long id, @Valid @RequestBody AssignRequest req) {
        return cases.assign(user.email(), id, req.analystEmail());
    }

    @PostMapping("/cases/{id}/notes")
    public NoteDto note(@AuthenticationPrincipal AuthUser user, @PathVariable Long id, @Valid @RequestBody NoteRequest req) {
        return cases.addNote(user.email(), id, req.note());
    }

    @PostMapping("/cases/{id}/resolve")
    public CaseDto resolve(@AuthenticationPrincipal AuthUser user, @PathVariable Long id, @Valid @RequestBody ResolveRequest req) {
        return cases.resolve(user.email(), id, req);
    }

    @PostMapping("/cases/{id}/close")
    public CaseDto close(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return cases.close(user.email(), id);
    }

    @GetMapping("/analysts")
    public List<AnalystDto> analysts() {
        return insights.analysts();
    }

    // ---- support desk
    @GetMapping("/tickets")
    public PageDto<TicketDto> tickets(@RequestParam(defaultValue = "true") boolean openOnly,
                                      @RequestParam(defaultValue = "0") int page,
                                      @RequestParam(defaultValue = "25") int size) {
        return support.queue(openOnly, page, size);
    }

    @GetMapping("/tickets/{id}")
    public TicketDetail ticket(@PathVariable Long id) {
        return support.agentDetail(id);
    }

    @PostMapping("/tickets/{id}/reply")
    public TicketDetail reply(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                              @Valid @RequestBody AgentReplyRequest req) {
        return support.agentReply(user.email(), id, req.body(), req.status());
    }

    // ---- money operations
    @PostMapping("/transactions/{id}/reverse")
    public TransactionResult reverse(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                                     @Valid @RequestBody ReverseRequest req) {
        return transactions.reverse(user.email(), id, req.reason());
    }

    @GetMapping("/reports/transactions")
    public ResponseEntity<String> report(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        if (to.isBefore(from) || from.plusDays(366).isBefore(to)) {
            return ResponseEntity.badRequest().body("Choose a date range of at most one year");
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"securepay-transactions-" + from + "-to-" + to + ".csv\"")
                .contentType(new MediaType("text", "csv"))
                .body(transactions.reportCsv(from, to));
    }

    // ---- insight
    @GetMapping("/network")
    public Network network(@RequestParam String accountNumber, @RequestParam(defaultValue = "2") int depth,
                           @RequestParam(defaultValue = "30") int days) {
        return insights.network(accountNumber, depth, days);
    }

    @GetMapping("/ml")
    public MlStatus ml() {
        return insights.ml();
    }

    /** Reviewed payments as training data for ml-service/training/train.py --feedback. No personal data. */
    @GetMapping(value = "/ml/training-data", produces = "text/csv")
    public ResponseEntity<String> trainingData(@AuthenticationPrincipal AuthUser user) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"analyst_feedback.csv\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(trainingData.csv(user.email()));
    }

    @GetMapping("/health")
    public Health health() {
        return insights.health();
    }

    @PostMapping("/simulations/{scenario}")
    public SimulationService.SimulationResult simulate(@AuthenticationPrincipal AuthUser user,
                                                       @PathVariable SimulationService.Scenario scenario) {
        return simulations.run(user.email(), scenario);
    }
}
