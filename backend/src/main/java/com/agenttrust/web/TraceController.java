package com.agenttrust.web;

import static com.agenttrust.web.OwnerCookie.owner;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.gateway.Decision;
import com.agenttrust.remote.MerchantReconciliation;
import com.agenttrust.trace.CallHistory;
import com.agenttrust.trace.ForwardTrace;
import com.agenttrust.trace.HistoryWitness;
import com.agenttrust.trace.TraceService;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

/** Read side: history and independent reconstruction. None of these endpoints writes. */
@org.springframework.context.annotation.Profile("legacy-test")
@RestController
@RequestMapping("/api")
class TraceController {
    private final MerchantReconciliation reconciliation;
    private final TraceService traces;
    private final CallHistory calls;

    private final HistoryWitness witness;
    private final ForwardTrace forward;

    TraceController(
            MerchantReconciliation reconciliation,
            TraceService traces,
            CallHistory calls,
            HistoryWitness witness,
            ForwardTrace forward) {
        this.reconciliation = reconciliation;
        this.forward = forward;
        this.witness = witness;
        this.traces = traces;
        this.calls = calls;
    }

    @GetMapping("/tasks/{id}/sources/{source}/requests")
    ForwardTrace.Result requests(
            @CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id, @PathVariable UUID source) {
        return forward.requests(id, owner(token), source);
    }

    record Checkpoint(String line) {}

    @GetMapping("/tasks/{id}/checkpoint")
    Checkpoint checkpoint(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        return new Checkpoint(witness.checkpoint(id, owner(token)).line());
    }

    @GetMapping("/tasks/{id}/rejected-attempts")
    List<CallHistory.Rejection> rejections(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        return calls.rejections(id, owner(token));
    }

    @GetMapping("/tasks/{id}/calls")
    List<CallHistory.Attempt> calls(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        return calls.calls(id, owner(token));
    }

    @GetMapping("/tasks/{id}/graph")
    TraceService.GraphView graph(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        return traces.graph(id, owner(token));
    }

    @GetMapping("/tasks/{id}/events")
    List<Evidence> events(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        return traces.history(id, owner(token)).events();
    }

    @GetMapping("/tasks/{id}/decisions")
    List<Decision> decisions(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        return traces.history(id, owner(token)).decisions();
    }

    @GetMapping("/events/{id}/trace-report")
    TraceService.Review report(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        return traces.review(id, owner(token));
    }

    @PostMapping("/events/{id}/reconstruct")
    TraceService.Review reconstruct(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        return report(token, id);
    }

    @GetMapping("/tasks/{id}/reconciliation")
    MerchantReconciliation.Report compare(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        return reconciliation.compare(id, OwnerCookie.owner(token));
    }
}
