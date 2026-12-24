package com.agenttrust.remote;

import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;
import static com.agenttrust.web.OwnerCookie.*;

import com.agenttrust.evidence.HistoryAnchors;
import jakarta.servlet.http.HttpServletResponse;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api")
record TaskApi(
        MandateService commands, TaskDeclarations declarations, Environment environment, ExecutorReconciliation audit) {
    @ExceptionHandler(Denied.class)
    ResponseEntity<?> error(Denied denied) {
        return ResponseEntity.status(denied.status)
                .body(obj(kv("reason", denied.getMessage()), kv("integrity", obj(kv("trusted", false)))));
    }

    @ExceptionHandler({IllegalArgumentException.class, NullPointerException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    void invalid() {}

    @PostMapping("/tasks")
    JsonNode submit(
            @CookieValue(name = NAME, required = false) String token,
            @RequestBody JsonNode input,
            HttpServletResponse response) {
        return declarations.request(
                null, owner(ensure(token, response, environment.matchesProfiles("demo"))), input, false);
    }

    @GetMapping("/tasks")
    Object history(@CookieValue(name = NAME, required = false) String token) {
        if (token == null) return List.of();
        return commands.journal()
                .db()
                .sql(
                        "select id,original_request from tasks where user_id=:owner and domain_id=:p order by created_at desc limit 100")
                .param("owner", owner(token))
                .param("p", PROFILE)
                .query((rs, i) -> obj(kv("id", rs.getString(1)), kv("originalRequest", rs.getString(2))))
                .list();
    }

    @PostMapping("/tasks/{id}/requests")
    JsonNode request(@CookieValue(NAME) String token, @PathVariable UUID id, @RequestBody JsonNode input) {
        return declarations.request(id, owner(token), input, false);
    }

    @PostMapping("/tasks/{id}/declaration-mandate")
    JsonNode renew(@CookieValue(NAME) String token, @PathVariable UUID id) {
        return declarations.request(id, owner(token), obj(), true);
    }

    @PostMapping("/tasks/{id}/confirm")
    JsonNode confirm(@CookieValue(NAME) String token, @PathVariable UUID id, @RequestBody JsonNode input) {
        return commands.confirm(id, owner(token), input);
    }

    @PostMapping("/events/{id}/confirm")
    JsonNode again(@CookieValue(NAME) String token, @PathVariable UUID id, @RequestBody JsonNode input) {
        return commands.again(id, owner(token), input);
    }

    @PostMapping("/tasks/{id}/revoke")
    void revoke(@CookieValue(NAME) String token, @PathVariable UUID id, @RequestBody JsonNode input) {
        commands.cancel(id, owner(token), Math.toIntExact(num(input, "version")));
    }

    TaskHistory read(UUID id, String token) {
        var tx = new TransactionTemplate(commands.tx().getTransactionManager());
        tx.setReadOnly(true);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return tx.execute(_ -> commands.journal().load(id, owner(token), false));
    }

    @GetMapping({"/tasks/{id}/graph", "/tasks/{id}/intent-view"})
    JsonNode view(@CookieValue(NAME) String token, @PathVariable UUID id) {
        return new TraceReportBuilder(read(id, token)).report(null);
    }

    @GetMapping("/events/{id}/trace-report")
    JsonNode trace(
            @CookieValue(NAME) String token,
            @PathVariable UUID id,
            @RequestParam(required = false) UUID fieldEvent,
            @RequestParam(required = false) String field) {
        var task = commands.journal().taskForEvent(id);
        var h = read(task, token);
        if (field != null || fieldEvent != null) {
            var inspection = h.inspections.get(fieldEvent == null ? id : fieldEvent);
            guard(
                    inspection != null
                            && inspection.findings().stream()
                                    .anyMatch(f -> f.field().equals(field)),
                    404,
                    "FIELD");
        }
        return new TraceReportBuilder(h).report(id, fieldEvent, field);
    }

    @GetMapping("/tasks/{id}/checkpoint")
    JsonNode checkpoint(@CookieValue(NAME) String token, @PathVariable UUID id) {
        var h = read(id, token);
        return obj(kv("line", new HistoryAnchors.Pin(id, h.all.size(), h.head()).line()));
    }

    @GetMapping("/tasks/{id}/reconciliation")
    Object compare(@CookieValue(NAME) String token, @PathVariable UUID id) {
        return audit.compare(read(id, token));
    }
}
