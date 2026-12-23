package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;
import static com.agenttrust.web.OwnerCookie.*;

import com.agenttrust.contract.*;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.file.*;
import java.util.*;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api")
record TaskApi(
        Mandates60 commands,
        Declarations60 declarations,
        org.springframework.core.env.Environment environment,
        ExecutorReconciliation audit) {
    @ExceptionHandler(Denied.class)
    org.springframework.http.ResponseEntity<?> error(Denied denied) {
        return org.springframework.http.ResponseEntity.status(denied.status)
                .body(obj("reason", denied.getMessage(), "integrity", obj("trusted", false)));
    }

    @ExceptionHandler({IllegalArgumentException.class, NullPointerException.class})
    @ResponseStatus(org.springframework.http.HttpStatus.BAD_REQUEST)
    void invalid() {}

    @PostMapping("/tasks")
    JsonNode submit(
            @CookieValue(name = NAME, required = false) String token,
            @RequestBody JsonNode input,
            HttpServletResponse response) {
        require(!input.has("domain"));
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
                .query((rs, i) -> obj("id", rs.getString(1), "originalRequest", rs.getString(2)))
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

    History60 read(UUID id, String token) {
        var tx = new TransactionTemplate(commands.tx().getTransactionManager());
        tx.setReadOnly(true);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return tx.execute(_ -> commands.journal().load(id, owner(token), false));
    }

    @GetMapping({"/tasks/{id}/graph", "/tasks/{id}/intent-view"})
    JsonNode view(@CookieValue(NAME) String token, @PathVariable UUID id) {
        return new Views60(read(id, token)).report(null);
    }

    @GetMapping("/events/{id}/trace-report")
    JsonNode trace(@CookieValue(NAME) String token, @PathVariable UUID id) {
        var task = new Grants60(commands.journal().db()).task(id);
        return new Views60(read(task, token)).report(id);
    }

    @GetMapping("/tasks/{id}/checkpoint")
    JsonNode checkpoint(@CookieValue(NAME) String token, @PathVariable UUID id) {
        var h = read(id, token);
        return obj("line", new com.agenttrust.evidence.HistoryAnchors.Pin(id, h.all.size(), h.head()).line());
    }

    @GetMapping("/tasks/{id}/reconciliation")
    Object compare(@CookieValue(NAME) String token, @PathVariable UUID id) {
        return audit.compare(read(id, token));
    }
}
