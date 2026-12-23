package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.remote.IntakeProtocol.*;

import com.agenttrust.authorization.*;
import com.agenttrust.evidence.*;
import com.agenttrust.procurement.ProcurementDomain;
import java.util.*;

record GrantScope(AuthorizationRepository auth, ProcurementDomain domain) {
    void verify(EvidenceGraph graph, Evidence grant) {
        var task = graph.taskId;
        int version = grant.authorizationVersion();
        var stored = auth.grant(task, version);
        var root = graph.timeline.getFirst().output();
        var request = root.get("request");
        Evidence candidate = null;
        var intent = domain.intent(request);
        if (version == 2) {
            candidate = graph.nodes.get(UUID.fromString(grant.input().get("target")));
            check(
                    candidate != null && candidate.eventType() == EXEC_REQ && candidate.authorizationVersion() == 1,
                    403,
                    "GRANT");
            intent = domain.approvedIntent(request, candidate).orElseThrow(() -> new Reject(403, "GRANT"));
        }
        check(
                stored.userId().equals(root.get("user"))
                        && stored.id().equals(grant.authorizationId())
                        && stored.intentVersion() == version
                        && stored.limits().equals(intent.limits())
                        && stored.actions().equals(String.join(",", intent.actions()))
                        && auth.matchesIntent(task, version, intent)
                        && grant.output().equals(domain.authorizationScope(request, intent, stored, candidate)),
                403,
                "GRANT");
    }
}
