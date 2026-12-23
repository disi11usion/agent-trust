package com.agenttrust.trace;

import static com.agenttrust.evidence.Evidence.Kind.*;

import com.agenttrust.evidence.*;
import com.agenttrust.gateway.MerchantObservation;
import com.agenttrust.trace.TraceReport.CallState;
import java.util.*;

/** Pair sibling declarations by attempt, independent of arrival order. */
public final class CallEvidence {
    private CallEvidence() {}

    static Map<UUID, CallState> check(
            EvidenceGraph graph,
            List<String> missing,
            List<TraceReport.Finding> findings,
            UUID pendingProposal,
            Evidence grant) {
        return check(graph, missing, findings, pendingProposal, grant, Long.MAX_VALUE);
    }

    static Map<UUID, CallState> check(
            EvidenceGraph graph,
            List<String> missing,
            List<TraceReport.Finding> findings,
            UUID pendingProposal,
            Evidence grant,
            long boundary) {

        var results = new HashMap<UUID, String>();
        var received = new HashMap<UUID, String>();
        var starts = new ArrayList<Evidence>();
        var recovered = new HashSet<UUID>();
        for (var event : graph.timeline) {
            if (!grant.authorizationId().equals(event.authorizationId())) continue;
            if (event.eventNo() > boundary && event.eventType() != ACK) continue;
            switch (event.eventType()) {
                case ACCEPT, RETRY -> {
                    if (Set.of("Merchant", "Calendar").contains(event.agentId())) continue;
                    starts.add(event);
                    if (event.input().containsKey("reusedFailure")) {
                        var cause = UUID.fromString(event.input().get("reusedFailure"));
                        findings.add(new TraceReport.Finding(
                                "REUSED_REPLAN_FAILURE",
                                event.parentEventId(),
                                "UNUSED",
                                cause.toString(),
                                event.input().get("signer"),
                                List.of(),
                                List.of(event.parentEventId(), cause)));
                    }
                    if (event.input().containsKey("anomaly"))
                        findings.add(new TraceReport.Finding(
                                event.input().get("anomaly"),
                                event.parentEventId(),
                                "PLAN_FAILURE",
                                "ABSENT",
                                event.input().get("signer"),
                                List.of(),
                                List.of(event.parentEventId())));
                }
                case ACK -> received.put(event.attemptId(), event.output().get("resultDigest"));
                case DECISION, RETURN, EXEC_REQ, FAILURE ->
                    results.put(event.attemptId(), event.input().get("wireDigest"));
                case DELEGATE -> {
                    var fields = event.input();
                    if ("true".equals(fields.get("drift")))
                        findings.add(new TraceReport.Finding(
                                "PARAMETER_DRIFT",
                                event.id(),
                                fields.get("expectedDigest"),
                                fields.get("requestDigest"),
                                event.output().get("issuer"),
                                List.of(),
                                List.of(event.id())));
                }
                default -> {}
            }
        }
        var states = new LinkedHashMap<UUID, CallState>();
        long now = System.currentTimeMillis();
        for (var start : starts) {
            var id = start.attemptId();
            String result = results.get(id), ack = received.get(id);
            CallState state;
            if (result == null && ack == null)
                state = now >= Long.parseLong(start.input().get("expiresAt")) ? CallState.UNKNOWN : CallState.PENDING;
            else if (result == null) state = CallState.UNREPORTED;
            else if (ack == null) state = CallState.UNCONFIRMED;
            else state = ack.equals(result) ? CallState.MATCHED : CallState.MISMATCH;
            states.put(id, state);
            if (state == CallState.MATCHED && start.eventType() == RETRY) {
                var trigger = graph.nodes.get(start.parentEventId());
                if (trigger.eventType() == DELEGATE
                        && graph.timeline.stream()
                                .anyMatch(e -> e.eventType() == RETURN
                                        && id.equals(e.attemptId())
                                        && graph.ancestors.contains(e.id()))) recovered.add(trigger.attemptId());
            }
            if ("false".equals(start.input().get("inScope")) && !start.id().equals(pendingProposal))
                missing.add("OUT_OF_SCOPE:" + id);
        }
        // Keep the original UNKNOWN state. Only a verified, consumed retry resolves its gap.
        states.forEach((id, state) -> {
            if (state != CallState.MATCHED && !(state == CallState.UNKNOWN && recovered.contains(id)))
                missing.add(state + ":" + id);
        });
        return Map.copyOf(states);
    }
    // A live decision must also account for later open calls.

    public static boolean incomplete(EvidenceGraph graph, Evidence grant, Evidence request) {
        graph.trace(request.id());
        var missing = new ArrayList<String>();
        var findings = new ArrayList<TraceReport.Finding>();
        check(graph, missing, findings, null, grant);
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
