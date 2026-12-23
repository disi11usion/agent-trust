package com.agenttrust.web;

import static com.agenttrust.web.OwnerCookie.owner;

import com.agenttrust.authorization.Proposal;
import com.agenttrust.procurement.ProcurementDomain;
import com.agenttrust.task.TaskRepository;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

/** User commands return signed mandates. Execution belongs to independent tools. */
@org.springframework.context.annotation.Profile("legacy-test")
@RestController
@RequestMapping("/api")
class TaskController {
    private final TaskRepository tasks;
    private final boolean demo;
    private final com.agenttrust.remote.PaymentConfirmation payments;
    private final com.agenttrust.remote.ExternalMandates external;
    private final com.agenttrust.task.Submission submission;

    TaskController(
            TaskRepository tasks,
            Environment environment,
            com.agenttrust.remote.ExternalMandates external,
            com.agenttrust.remote.PaymentConfirmation payments,
            com.agenttrust.task.Submission submission) {
        this.payments = payments;
        this.external = external;
        this.submission = submission;
        this.demo = environment.matchesProfiles("demo");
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
        return submission.submit(owner(OwnerCookie.ensure(token, response, demo)), input.originalRequest(), domain);
    }

    @GetMapping("/tasks")
    List<TaskRepository.TaskSummary> history(@CookieValue(name = OwnerCookie.NAME, required = false) String token) {
        return token == null ? List.of() : tasks.history(owner(token));
    }

    @PostMapping(value = "/tasks/{id}/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
    Object confirm(
            @CookieValue(OwnerCookie.NAME) String token,
            @PathVariable UUID id,
            @Valid @RequestBody Confirmation confirmation) {
        String user = owner(token);
        return external.confirm(id, user, confirmation.version(), confirmation.inputs());
    }

    @PostMapping(value = "/tasks/{id}/recover", consumes = MediaType.APPLICATION_JSON_VALUE)
    void recover(
            @CookieValue(OwnerCookie.NAME) String token,
            @PathVariable UUID id,
            @Valid @RequestBody Confirmation confirmation) {
        var user = owner(token);
        tasks.owned(id, user);
        throw com.agenttrust.remote.ExternalMandates.retired();
    }

    @PostMapping(value = "/tasks/{id}/approve", consumes = MediaType.APPLICATION_JSON_VALUE)
    Object approve(
            @CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id, @Valid @RequestBody Approval approval) {
        String user = owner(token);
        return external.approve(id, user, approval.version(), approval.eventId(), approval.requestHash());
    }

    @PostMapping("/tasks/{id}/revoke")
    void revoke(
            @CookieValue(OwnerCookie.NAME) String token,
            @PathVariable UUID id,
            @RequestBody(required = false) Revocation revocation) {
        int version = revocation == null || revocation.version() == null ? 1 : revocation.version();
        String user = owner(token);
        external.revoke(id, user, version);
    }

    @PostMapping("/events/{id}/execute")
    Object execute(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        String user = owner(token);
        return payments.issue(id, user);
    }
}
