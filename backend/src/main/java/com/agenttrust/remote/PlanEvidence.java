package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.remote.Registration.reference;

import com.agenttrust.evidence.*;
import java.util.*;

final class PlanEvidence {
    private PlanEvidence() {}

    static void validate(EvidenceGraph graph, Evidence grant, List<Evidence> provided, Map<String, String> fields) {
        var plans = graph.timeline.stream()
                .filter(e -> grant.authorizationId().equals(e.authorizationId())
                        && e.eventType() == DECISION
                        && "PLAN".equals(e.action()))
                .toList();
        if (provided.isEmpty()) {
            if (graph.timeline.stream()
                    .anyMatch(e -> grant.authorizationId().equals(e.authorizationId())
                            && e.eventType() == DELEGATE
                            && "PLAN".equals(e.action()))) fields.put("anomaly", "UNEXPLAINED_REPLAN");
            return;
        }
        reference(provided.size() == 2 && !plans.isEmpty() && provided.getFirst() == plans.getLast());
        var failure = provided.getLast();
        reference(failure.eventType() == FAILURE
                && "SEARCH".equals(failure.action())
                && failure.sourceType() == Evidence.Source.TRUSTED_TOOL
                && "NO_STOCK".equals(failure.output().get("error"))
                && plans.getLast()
                        .id()
                        .toString()
                        .equals(graph.nodes.get(failure.parentEventId()).input().get("planId"))
                && graph.timeline.stream()
                        .noneMatch(e -> e.eventType() == DELEGATE
                                && "PLAN".equals(e.action())
                                && graph.sources(e, Evidence.Relation.DATA).contains(failure)));
    }
}
