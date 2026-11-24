package com.securepay.controller;

import com.securepay.dto.CaseDtos.CaseDto;
import com.securepay.security.AuthUser;
import com.securepay.service.FraudCaseService;
import com.securepay.service.SupportService;
import com.securepay.service.SupportService.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/support")
public class SupportController {

    private final SupportService support;
    private final FraudCaseService cases;

    public SupportController(SupportService support, FraudCaseService cases) {
        this.support = support;
        this.cases = cases;
    }

    @GetMapping("/faq")
    public List<Faq> faq() {
        return support.faqs();
    }

    @PostMapping("/assistant")
    public AssistantAnswer ask(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody AskRequest req) {
        return support.ask(user.id(), req.question());
    }

    @GetMapping("/tickets")
    public List<TicketDto> tickets(@AuthenticationPrincipal AuthUser user) {
        return support.mine(user.id());
    }

    @PostMapping("/tickets")
    @ResponseStatus(HttpStatus.CREATED)
    public TicketDetail create(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody CreateTicketRequest req) {
        return support.create(user.id(), req);
    }

    @GetMapping("/tickets/{id}")
    public TicketDetail ticket(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return support.mineDetail(user.id(), id);
    }

    @PostMapping("/tickets/{id}/messages")
    public TicketDetail reply(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                              @Valid @RequestBody MessageRequest req) {
        return support.customerReply(user.id(), id, req.body());
    }

    @PostMapping("/tickets/{id}/close")
    public TicketDetail close(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return support.customerClose(user.id(), id);
    }

    /** The customer's own disputes and their status. */
    @GetMapping("/disputes")
    public List<CaseDto> disputes(@AuthenticationPrincipal AuthUser user) {
        return cases.forCustomer(user.id());
    }
}
