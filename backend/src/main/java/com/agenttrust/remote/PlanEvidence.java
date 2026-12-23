package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.remote.Registration.reference;

import com.agenttrust.evidence.*;
import java.util.*;

final class PlanEvidence {
    private PlanEvidence() {}

    static void validate(EvidenceGraph graph, Evidence grant, List<Evidence> provided, Map<String, String> fields) {
        if (provided.isEmpty()) {
            if (graph.timeline.stream()
                    .anyMatch(e -> grant.authorizationId().equals(e.authorizationId())
                            && e.eventType() == DELEGATE
                            && "PLAN".equals(e.action()))) fields.put("anomaly", "UNEXPLAINED_REPLAN");
            return;
        }
        reference(provided.size() == 2);
        var plan = provided.getFirst();
        var failure = provided.getLast();
        reference(plan.eventType() == DECISION
                && "PLAN".equals(plan.action())
                && failure.eventType() == FAILURE
                && grant.authorizationId().equals(plan.authorizationId())
                && grant.authorizationId().equals(failure.authorizationId()));

        // A real but unusual justification is evidence, not an admission failure.
        if (!"SEARCH".equals(failure.action())
                || failure.sourceType() != Evidence.Source.TRUSTED_TOOL
                || !"NO_STOCK".equals(failure.output().get("error"))) fields.put("anomaly", "ATYPICAL_REPLAN_REASON");
        if (graph.timeline.stream()
                .anyMatch(e -> e.eventType() == DELEGATE
                        && "PLAN".equals(e.action())
                        && graph.sources(e, Evidence.Relation.DATA).contains(failure)))
            fields.put("reusedFailure", failure.id().toString());
    }
}
