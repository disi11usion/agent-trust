package com.agenttrust.gateway;

import static com.agenttrust.evidence.Evidence.Kind.*;

import com.agenttrust.evidence.*;
import java.util.*;

/** Only for a fully verified settlement graph. A decision by itself never proves execution. */
public record MerchantObservation(
        UUID requestId,
        String action,
        String state,
        String executionId,
        UUID conclusionId,
        String reasonCode,
        boolean afterRevocation,
        Long executedAt,
        java.time.Instant observedAt,
        UUID verdictId,
        UUID resultId) {
    public static MerchantObservation read(EvidenceGraph graph, Evidence request) {
        Evidence verdict = null;
        Evidence result = null;
        for (var event : graph.timeline) {
            if (event.eventType() == VERDICT
                    && request.id().equals(event.parentEventId())
                    && (verdict == null || !"TRUSTED".equals(verdict.output().get("value")))) verdict = event;
            if (event.eventType() == EXEC_RESULT
                    && request.id().toString().equals(event.input().get("requestId"))) {
                result = event;
                verdict = graph.nodes.get(event.parentEventId());
                break;
            }
        }
        String state = graph.executionConflicts.contains(request.id())
                ? "MISMATCH"
                : result != null
                        ? "EXECUTED"
                        : verdict == null
                                ? "PROPOSED"
                                : switch (verdict.output().get("value")) {
                                    case "TRUSTED" -> "AWAITING_RECEIPT";
                                    case "NEEDS_APPROVAL" -> "NEEDS_APPROVAL";
                                    default -> "DENIED";
                                };
        return new MerchantObservation(
                request.id(),
                request.action(),
                state,
                result == null ? null : result.output().get("executionId"),
                verdict == null ? null : UUID.fromString(verdict.output().get("conclusionId")),
                verdict == null ? null : verdict.output().get("reasonCode"),
                result != null && "true".equals(result.input().get("afterRevocation")),
                result == null ? null : Long.valueOf(result.output().get("executedAt")),
                result == null ? null : result.occurredAt(),
                verdict == null ? null : verdict.id(),
                result == null ? null : result.id());
    }

    public static List<MerchantObservation> all(EvidenceGraph graph) {
        return graph.timeline.stream()
                .filter(e -> e.eventType() == EXEC_REQ)
                .map(e -> read(graph, e))
                .toList();
    }

    public static void calls(
            EvidenceGraph graph, Map<UUID, com.agenttrust.trace.TraceReport.CallState> states, Set<String> gaps) {
        for (var start : graph.timeline) {
            if (start.eventType() != ACCEPT || !Set.of("Merchant", "Calendar").contains(start.agentId())) continue;
            var id = start.attemptId();
            boolean result = graph.timeline.stream()
                    .anyMatch(e -> id.equals(e.attemptId())
                            && (e.eventType() == EXEC_RESULT
                                    || e.eventType() == VERDICT
                                            && !"TRUSTED".equals(e.output().get("value"))));
            if (result) continue;
            var request = graph.nodes.get(UUID.fromString(start.input().get("requestId")));
            if (read(graph, request).resultId() != null) continue;
            var state =
                    System.currentTimeMillis() >= Long.parseLong(start.input().get("expiresAt"))
                            ? com.agenttrust.trace.TraceReport.CallState.UNKNOWN
                            : com.agenttrust.trace.TraceReport.CallState.PENDING;
            states.put(id, state);
            gaps.add(state + ":" + id);
        }
    }
}
