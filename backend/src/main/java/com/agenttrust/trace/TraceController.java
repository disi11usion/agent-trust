package com.agenttrust.trace;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.*;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
class TraceController {
    private static final String COOKIE = "agent_trust_owner";
    private final ProcurementService purchases;
    private final ProcurementRepository tasks;
    private final TraceService traces;
    private final DiagnosticService diagnostics;

    TraceController(ProcurementService purchases, ProcurementRepository tasks, TraceService traces, DiagnosticService diagnostics) {
        this.purchases = purchases;
        this.tasks = tasks;
        this.traces = traces;
        this.diagnostics = diagnostics;
    }

    private String owner(String token) {
        if (token==null || !token.matches("[0-9a-f]{64}")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return Canonical.hash("owner",token);
    }

    record Submit(@NotBlank String originalRequest) {}
    record Confirmation(int version, @NotNull ProcurementRuntime.Inputs inputs) {}

    @PostMapping(value="/tasks",consumes=MediaType.APPLICATION_JSON_VALUE)
    ProcurementService.Proposal submit(@CookieValue(name=COOKIE,required=false) String token,
                                       @Valid @RequestBody Submit input, HttpServletResponse response) {
        if (token==null) {
            token = HexFormat.of().formatHex(new SecureRandom().generateSeed(32));
            response.addHeader(HttpHeaders.SET_COOKIE,ResponseCookie.from(COOKIE,token)
                    .path("/api").httpOnly(true).sameSite("Strict").maxAge(Duration.ofDays(7)).build().toString());
        }
        return purchases.submit(owner(token),input.originalRequest());
    }

    @GetMapping("/tasks")
    List<ProcurementRepository.TaskSummary> history(@CookieValue(name=COOKIE,required=false) String token) {
        return token==null ? List.of() : tasks.history(owner(token));
    }

    @PostMapping(value="/tasks/{id}/confirm",consumes=MediaType.APPLICATION_JSON_VALUE)
    CriticalGateway.Outcome confirm(@CookieValue(COOKIE) String token, @PathVariable UUID id,
                                    @Valid @RequestBody Confirmation confirmation) {
        return purchases.confirm(id,owner(token),confirmation.version(),confirmation.inputs());
    }

    record Approval(int version, @NotNull UUID eventId, @NotBlank String requestHash) {}

    @PostMapping(value="/tasks/{id}/approve",consumes=MediaType.APPLICATION_JSON_VALUE)
    CriticalGateway.Outcome approve(@CookieValue(COOKIE) String token, @PathVariable UUID id,
                                    @Valid @RequestBody Approval approval) {
        return purchases.approve(id,owner(token),approval.version(),approval.eventId(),approval.requestHash());
    }

    record Revocation(Integer version) {}

    @PostMapping("/tasks/{id}/revoke")
    void revoke(@CookieValue(COOKIE) String token, @PathVariable UUID id,
                @RequestBody(required=false) Revocation revocation) {
        purchases.revoke(id,owner(token),revocation==null || revocation.version()==null ? 1 : revocation.version());
    }

    @PostMapping("/events/{id}/execute")
    CriticalGateway.Outcome pay(@CookieValue(COOKIE) String token, @PathVariable UUID id) {
        return purchases.execute(id,owner(token));
    }

    @GetMapping("/tasks/{id}/diagnostics")
    DiagnosticService.Diagnostics diagnostics(@CookieValue(COOKIE) String token, @PathVariable UUID id,
                                              @RequestParam(required=false) UUID reference) {
        return diagnostics.analyze(id,owner(token),reference);
    }

    @GetMapping("/tasks/{id}/graph")
    TraceService.History graph(@CookieValue(COOKIE) String token, @PathVariable UUID id) {
        return traces.history(id,owner(token));
    }

    @GetMapping("/tasks/{id}/events")
    List<Evidence> events(@CookieValue(COOKIE) String token, @PathVariable UUID id) {
        return graph(token,id).events();
    }

    @GetMapping("/tasks/{id}/decisions")
    List<ProcurementRepository.Decision> decisions(@CookieValue(COOKIE) String token, @PathVariable UUID id) {
        return graph(token,id).decisions();
    }

    @GetMapping("/events/{id}/trace-report")
    TraceService.Review report(@CookieValue(COOKIE) String token, @PathVariable UUID id) {
        return traces.review(id,owner(token));
    }

    @PostMapping("/events/{id}/reconstruct")
    TraceService.Review reconstruct(@CookieValue(COOKIE) String token, @PathVariable UUID id) {
        return report(token,id);
    }
}
