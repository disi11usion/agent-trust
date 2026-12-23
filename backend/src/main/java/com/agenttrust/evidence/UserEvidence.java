package com.agenttrust.evidence;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;

import com.agenttrust.authorization.Grant;
import com.agenttrust.procurement.ProcurementDomain;
import com.agenttrust.task.Task;
import java.util.*;
import org.springframework.stereotype.Component;

/** Only platform-owned user actions may start or replace a grant. Never dispatches work. */
@Component
public record UserEvidence(EvidenceRepository store, PlatformKeys keys, com.agenttrust.domain.DomainRegistry domains) {
    private EvidenceChain writer(Task task, List<Evidence> verified) {
        return new EvidenceChain(store, keys, domains.of(task).evidenceProfile(), task.id(), verified);
    }

    public void root(Task task) {
        boolean meeting = task.domainId().equals(com.agenttrust.scheduling.SchedulingDomain.ID);
        writer(task, List.of())
                .append(
                        ROOT,
                        "User",
                        null,
                        null,
                        null,
                        null,
                        UUID.randomUUID(),
                        "SUBMIT",
                        Map.of(
                                "user",
                                task.userId(),
                                "request",
                                task.originalRequest(),
                                "flow",
                                "external",
                                "intakeVersion",
                                meeting ? "59" : "58",
                                "rulesVersion",
                                meeting
                                        ? com.agenttrust.scheduling.SchedulingDomain.EXTERNAL_RULES
                                        : ProcurementDomain.EXTERNAL_RULES),
                        TRUSTED_PLATFORM,
                        List.of());
    }

    public Evidence authorize(
            Task task, List<Evidence> history, Grant grant, Map<String, String> scope, Map<String, String> proof) {
        return writer(task, history)
                .append(
                        AUTHORIZE,
                        "User",
                        history.getFirst(),
                        grant.id(),
                        grant.version(),
                        null,
                        UUID.randomUUID(),
                        "CONFIRM",
                        scope,
                        USER_CONFIRMED,
                        List.of(),
                        proof);
    }

    public Evidence payment(Task task, List<Evidence> history, Evidence request, Map<String, String> proof) {
        return writer(task, history)
                .append(
                        PAYMENT_CONFIRM,
                        "User",
                        request,
                        request.authorizationId(),
                        request.authorizationVersion(),
                        null,
                        UUID.randomUUID(),
                        "PAY",
                        request.output(),
                        USER_CONFIRMED,
                        List.of(),
                        proof);
    }

    public Evidence revoke(Task task, List<Evidence> history, String reason) {
        // Revocation concerns the active grant. A peer-controlled tail may already be at maximum depth.
        var chain = writer(task, history);
        var grant = chain.authorization();
        return chain.append(
                REVOKE,
                "Gateway",
                grant,
                grant.authorizationId(),
                grant.authorizationVersion(),
                null,
                UUID.randomUUID(),
                "REVOKE",
                Map.of("user", task.userId(), "reason", reason),
                TRUSTED_PLATFORM,
                List.of());
    }
}
