package com.agenttrust.trace;

import com.agenttrust.evidence.*;
import com.agenttrust.gateway.MerchantObservation;
import java.util.*;

/** Historical request inputs end at the proposal. Live issuance must also check later open calls. */
public final class RunHealth {
    private RunHealth() {}

    public static boolean incomplete(EvidenceGraph graph, Evidence grant, Evidence request) {
        graph.trace(request.id());
        var missing = new ArrayList<String>();
        var findings = new ArrayList<TraceReport.Finding>();
        CallEvidence.check(graph, missing, findings, null, grant);
        var pending = new HashMap<UUID, TraceReport.CallState>();
        MerchantObservation.calls(graph, pending, new HashSet<>());
        // Concurrent deliveries for the same application share one decision and execution.
        for (var id : pending.keySet()) {
            var start = graph.timeline.stream()
                    .filter(e -> e.eventType() == Evidence.Kind.ACCEPT && id.equals(e.attemptId()))
                    .findFirst()
                    .orElseThrow();
            if (start.authorizationId().equals(grant.authorizationId())
                    && !request.id().toString().equals(start.input().get("requestId"))) return true;
        }
        return !missing.isEmpty() || !findings.isEmpty();
    }
}
