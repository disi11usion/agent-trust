package com.agenttrust.web;

import static com.agenttrust.web.OwnerCookie.owner;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.gateway.Decision;
import com.agenttrust.trace.TraceService;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

/** Read side: history and independent reconstruction. None of these endpoints writes. */
@RestController
@RequestMapping("/api")
class TraceController {
    private final TraceService traces;

    TraceController(TraceService traces) {
        this.traces = traces;
    }

    @GetMapping("/tasks/{id}/graph")
    TraceService.History graph(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        return traces.history(id, owner(token));
    }

    @GetMapping("/tasks/{id}/events")
    List<Evidence> events(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        return graph(token, id).events();
    }

    @GetMapping("/tasks/{id}/decisions")
    List<Decision> decisions(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        return graph(token, id).decisions();
    }

    @GetMapping("/events/{id}/trace-report")
    TraceService.Review report(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        return traces.review(id, owner(token));
    }

    @PostMapping("/events/{id}/reconstruct")
    TraceService.Review reconstruct(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        return report(token, id);
    }
}
