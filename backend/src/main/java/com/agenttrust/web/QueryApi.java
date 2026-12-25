package com.agenttrust.web;

import static com.agenttrust.protocol.Registry.*;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.trace.TaskQueryService;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/v1/query")
record QueryApi(TaskQueryService queries) {
    @ExceptionHandler(Denied.class)
    ResponseEntity<?> error(Denied denied) {
        return ResponseEntity.status(denied.status)
                .body(obj(kv("reason", denied.getMessage()), kv("integrity", obj(kv("trusted", false)))));
    }

    @ExceptionHandler({IllegalArgumentException.class, NullPointerException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    void invalid() {}

    @GetMapping("/tasks")
    Object history(@RequestHeader("X-Subject") String token) {
        return queries.recent(token);
    }

    @GetMapping("/tasks/{id}/view")
    JsonNode view(@RequestHeader("X-Subject") String token, @PathVariable UUID id) {
        return queries.view(id, token);
    }

    @GetMapping("/events/{id}/trace-report")
    JsonNode trace(
            @RequestHeader("X-Subject") String token,
            @PathVariable UUID id,
            @RequestParam(required = false) UUID fieldEvent,
            @RequestParam(required = false) String field) {
        return queries.trace(id, token, fieldEvent, field);
    }

    @GetMapping("/tasks/{id}/checkpoint")
    JsonNode checkpoint(@RequestHeader("X-Subject") String token, @PathVariable UUID id) {
        return queries.checkpoint(id, token);
    }

    @GetMapping("/tasks/{id}/reconciliation")
    Object compare(@RequestHeader("X-Subject") String token, @PathVariable UUID id) {
        return queries.compare(id, token);
    }
}
