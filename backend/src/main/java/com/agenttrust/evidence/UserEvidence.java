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
public record UserEvidence(EvidenceRepository store, PlatformKeys keys, ProcurementDomain domain) {
    private EvidenceChain writer(Task task, List<Evidence> verified) {
        return new EvidenceChain(store, keys, domain.evidenceProfile(), task.id(), verified);
    }

    public void root(Task task) {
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
                                "57",
                                "rulesVersion",
                                ProcurementDomain.EXTERNAL_RULES),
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

    public Evidence revoke(Task task, List<Evidence> history, String reason) {
        var last = history.getLast();
        return writer(task, history)
                .append(
                        REVOKE,
                        "Gateway",
                        last,
                        last.authorizationId(),
                        last.authorizationVersion(),
                        null,
                        UUID.randomUUID(),
                        "REVOKE",
                        Map.of("user", task.userId(), "reason", reason),
                        TRUSTED_PLATFORM,
                        List.of());
    }
}
