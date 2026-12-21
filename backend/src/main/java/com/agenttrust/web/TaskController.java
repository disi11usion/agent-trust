package com.agenttrust.web;

import static com.agenttrust.web.OwnerCookie.owner;

import com.agenttrust.authorization.Proposal;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.procurement.ProcurementDomain;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.workflow.ConfirmationRecovery;
import com.agenttrust.workflow.DomainService;
import com.agenttrust.workflow.TaskWorkflow;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Write side: submit, confirm, approve, revoke and execute. Confirm and approve go to the task's domain. */
@RestController
@RequestMapping("/api")
class TaskController {
    private final Map<String, DomainService> services = new HashMap<>();
    private final TaskWorkflow workflow;
    private final ConfirmationRecovery recovery;
    private final TaskRepository tasks;
    private final boolean demo;

    TaskController(
            List<DomainService> installed,
            TaskWorkflow workflow,
            ConfirmationRecovery recovery,
            TaskRepository tasks,
            Environment environment) {
        this.demo = environment.matchesProfiles("demo");
        for (var service : installed) services.put(service.domainId(), service);
        this.workflow = workflow;
        this.recovery = recovery;
        this.tasks = tasks;
    }

    /** {@code domain} defaults to procurement so existing clients keep working. */
    record Submit(@NotBlank String originalRequest, String domain) {}

    record Confirmation(int version, @NotBlank String inputs) {}

    record Approval(
            int version, @NotNull UUID eventId, @NotBlank String requestHash) {}

    record Revocation(Integer version) {}

    @PostMapping(value = "/tasks", consumes = MediaType.APPLICATION_JSON_VALUE)
    Proposal submit(
            @CookieValue(name = OwnerCookie.NAME, required = false) String token,
            @Valid @RequestBody Submit input,
            HttpServletResponse response) {
        String domain = input.domain() == null ? ProcurementDomain.ID : input.domain();
        if (!services.containsKey(domain)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown domain");
        return workflow.submit(owner(OwnerCookie.ensure(token, response, demo)), input.originalRequest(), domain);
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
        String user = owner(token);
        return service(id, user).confirm(id, user, confirmation.version(), confirmation.inputs());
    }

    @PostMapping(value = "/tasks/{id}/recover", consumes = MediaType.APPLICATION_JSON_VALUE)
    CriticalGateway.Outcome recover(
            @CookieValue(OwnerCookie.NAME) String token,
            @PathVariable UUID id,
            @Valid @RequestBody Confirmation confirmation) {
        var user = owner(token);
        return recovery.recover(id, user, confirmation.version(), confirmation.inputs(), service(id, user));
    }

    @PostMapping(value = "/tasks/{id}/approve", consumes = MediaType.APPLICATION_JSON_VALUE)
    CriticalGateway.Outcome approve(
            @CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id, @Valid @RequestBody Approval approval) {
        String user = owner(token);
        return service(id, user).approve(id, user, approval.version(), approval.eventId(), approval.requestHash());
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

    // The stored domain decides which workflow runs; the services re-check it under the task lock.
    private DomainService service(UUID task, String user) {
        var service = services.get(tasks.owned(task, user).domainId());
        if (service == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "No workflow for this domain");
        return service;
    }
}
