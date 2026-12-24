package com.agenttrust.web;

import static com.agenttrust.protocol.Registry.*;
import static com.agenttrust.protocol.Wire.*;
import static com.agenttrust.web.OwnerCookie.*;

import com.agenttrust.ledger.MandateService;
import com.agenttrust.ledger.TaskDeclarations;
import com.agenttrust.trace.TaskQueryService;
import jakarta.servlet.http.HttpServletResponse;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api")
record TaskApi(
        MandateService commands, TaskDeclarations declarations, Environment environment, TaskQueryService queries) {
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
        return queries.recent(owner(token));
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

    @GetMapping({"/tasks/{id}/graph", "/tasks/{id}/intent-view"})
    JsonNode view(@CookieValue(NAME) String token, @PathVariable UUID id) {
        return queries.view(id, owner(token));
    }

    @GetMapping("/events/{id}/trace-report")
    JsonNode trace(
            @CookieValue(NAME) String token,
            @PathVariable UUID id,
            @RequestParam(required = false) UUID fieldEvent,
            @RequestParam(required = false) String field) {
        return queries.trace(id, owner(token), fieldEvent, field);
    }

    @GetMapping("/tasks/{id}/checkpoint")
    JsonNode checkpoint(@CookieValue(NAME) String token, @PathVariable UUID id) {
        return queries.checkpoint(id, owner(token));
    }

    @GetMapping("/tasks/{id}/reconciliation")
    Object compare(@CookieValue(NAME) String token, @PathVariable UUID id) {
        return queries.compare(id, owner(token));
    }
}
