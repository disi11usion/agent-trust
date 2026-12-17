package com.agenttrust.web;

import static com.agenttrust.web.OwnerCookie.owner;

import com.agenttrust.authorization.Proposal;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.procurement.ProcurementService;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.workflow.TaskWorkflow;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

/** Write side: submit, confirm, approve, revoke and execute. */
@RestController
@RequestMapping("/api")
class TaskController {
    private final ProcurementService purchases;
    private final TaskWorkflow workflow;
    private final TaskRepository tasks;

    TaskController(ProcurementService purchases, TaskWorkflow workflow, TaskRepository tasks) {
        this.purchases = purchases;
        this.workflow = workflow;
        this.tasks = tasks;
    }

    record Submit(@NotBlank String originalRequest) {}

    record Confirmation(int version, @NotNull Scenario inputs) {}

    record Approval(
            int version, @NotNull UUID eventId, @NotBlank String requestHash) {}

    record Revocation(Integer version) {}

    @PostMapping(value = "/tasks", consumes = MediaType.APPLICATION_JSON_VALUE)
    Proposal submit(
            @CookieValue(name = OwnerCookie.NAME, required = false) String token,
            @Valid @RequestBody Submit input,
            HttpServletResponse response) {
        return purchases.submit(owner(OwnerCookie.ensure(token, response)), input.originalRequest());
    }

    @GetMapping("/tasks")
    List<TaskRepository.TaskSummary> history(@CookieValue(name = OwnerCookie.NAME, required = false) String token) {
        return token == null ? List.of() : tasks.history(owner(token));
    }

    @PostMapping(value = "/tasks/{id}/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
    CriticalGateway.Outcome confirm(
            @CookieValue(OwnerCookie.NAME) String token,
            @PathVariable UUID id,
            @Valid @RequestBody Confirmation confirmation) {
        return purchases.confirm(id, owner(token), confirmation.version(), confirmation.inputs());
    }

    @PostMapping(value = "/tasks/{id}/approve", consumes = MediaType.APPLICATION_JSON_VALUE)
    CriticalGateway.Outcome approve(
            @CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id, @Valid @RequestBody Approval approval) {
        return purchases.approve(id, owner(token), approval.version(), approval.eventId(), approval.requestHash());
    }

    @PostMapping("/tasks/{id}/revoke")
    void revoke(
            @CookieValue(OwnerCookie.NAME) String token,
            @PathVariable UUID id,
            @RequestBody(required = false) Revocation revocation) {
        int version = revocation == null || revocation.version() == null ? 1 : revocation.version();
        workflow.revoke(id, owner(token), version);
    }

    @PostMapping("/events/{id}/execute")
    CriticalGateway.Outcome execute(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        return workflow.execute(id, owner(token));
    }
}
