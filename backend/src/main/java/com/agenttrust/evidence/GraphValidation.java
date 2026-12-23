package com.agenttrust.evidence;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Relation.AUTHORIZATION;
import static com.agenttrust.evidence.Evidence.Relation.INVOCATION;
import static com.agenttrust.evidence.Evidence.Relation.REPLAN_OF;
import static com.agenttrust.evidence.Evidence.Relation.RETRY_OF;

import java.util.*;

/** Structural checks run once on the complete graph, before any prefix is trusted. */
final class GraphValidation {
    private GraphValidation() {}

    static void validate(EvidenceGraph graph) {
        Evidence root = graph.timeline.getFirst();
        if (root.eventType() != ROOT) graph.errors.add("WRONG_ROOT");
        Map<UUID, Integer> depths = new HashMap<>();
        var attempts = new HashSet<UUID>();
        var delegates = new HashSet<UUID>();
        var accepted = new HashSet<UUID>();
        var completed = new HashSet<UUID>();
        var triggers = new HashSet<UUID>();
        Evidence grant = null;
        Evidence previous = null;
        // Parents must already be in the depth index, ruling out cycles and forward references.
        for (Evidence event : graph.timeline) {
            if (event.eventType() == AUTHORIZE) {
                if (grant == null
                        ? !Integer.valueOf(1).equals(event.authorizationVersion())
                        : previous.eventType() != REVOKE
                                || event.authorizationVersion() != grant.authorizationVersion() + 1) {
                    graph.errors.add("INVALID_GRANT_SEQUENCE");
                }
                grant = event;
            } else if (event.eventType() != ROOT
                    && (grant == null
                            || !Objects.equals(grant.authorizationId(), event.authorizationId())
                            || !Objects.equals(grant.authorizationVersion(), event.authorizationVersion()))) {
                graph.errors.add("STALE_GRANT");
            }
            previous = event;
            if (!root.id().equals(event.rootEventId())
                    || event.eventNo() != depths.size() + 1L
                    || (event.schemaVersion() != 1
                            && event.schemaVersion() != SCHEMA
                            && event.schemaVersion() != EXTERNAL)
                    || event.schemaVersion() != root.schemaVersion()
                    || !(event.eventType() == FAILURE ? "FAILED" : "SUCCESS").equals(event.status())) {
                graph.errors.add("INVALID_SEQUENCE:" + event.id());
            }
            int depth = 1;
            for (Edge edge : graph.dependencies(event.id())) {
                var upstream = graph.nodes.get(edge.upstreamId());
                if (upstream.eventNo() >= event.eventNo()) graph.errors.add("CYCLE_OR_FORWARD_EDGE");
                if (!(event.eventType() == AUTHORIZE && upstream.eventType() == ROOT)
                        && !Objects.equals(event.authorizationVersion(), upstream.authorizationVersion())) {
                    graph.errors.add("VERSION_MISMATCH");
                }
                depth = Math.max(depth, depths.getOrDefault(upstream.id(), 0) + 1);
            }
            depths.put(event.id(), depth);
            if (depth > 64) graph.errors.add("DEPTH_LIMIT");
            var callers = graph.sources(event, INVOCATION);
            if (event.eventType() == ROOT) {
                if (event != root
                        || event.parentEventId() != null
                        || !graph.dependencies(event.id()).isEmpty()
                        || event.authorizationId() != null
                        || !"User".equals(event.agentId())) graph.errors.add("INVALID_ROOT");
                continue;
            }
            if (callers.size() != 1 || !callers.getFirst().id().equals(event.parentEventId())) {
                graph.errors.add("MISSING_CALLER:" + event.id());
                continue;
            }
            var parent = callers.getFirst();
            if (event.schemaVersion() >= SCHEMA
                    && (!parent.agentId().equals(event.input().get("caller"))
                            || !parent.id().toString().equals(event.input().get("from"))))
                graph.errors.add("INVALID_CONTEXT:" + event.id());
            if (event.eventType() == DELEGATE && !delegates.add(event.delegationId())
                    || (event.eventType() == DELEGATE || event.eventType() == RETRY) && !attempts.add(event.attemptId())
                    || event.eventType() == ACCEPT && !accepted.add(event.attemptId())
                    || Set.of(FAILURE, RETURN, EXEC_REQ).contains(event.eventType())
                            && !completed.add(event.attemptId())
                    || event.eventType() == RETRY && !triggers.add(parent.id()))
                graph.errors.add("REUSED_CALL:" + event.id());
            for (var edge : graph.dependencies(event.id())) {
                boolean valid = switch (edge.kind()) {
                    case AUTHORIZATION -> event.eventType() == DELEGATE;
                    case RETRY_OF -> event.eventType() == RETRY;
                    case REPLAN_OF -> event.eventType() == REPLAN;
                    case DECISION -> event.eventType() == DECISION;
                    case DATA ->
                        Set.of(RETURN, DECISION, EXEC_REQ, EXEC_RESULT, REPLAN).contains(event.eventType())
                                || event.schemaVersion() == EXTERNAL
                                        && Set.of(DELEGATE, INGEST, FAILURE).contains(event.eventType())
                                || event.eventType() == FAILURE
                                        && graph.nodes.get(edge.upstreamId()).eventType() == RETURN;
                    case INVOCATION -> true;
                };
                if (!valid) graph.errors.add("ILLEGAL_RELATION:" + event.id());
            }
            if (!legal(graph, event, parent)) graph.errors.add("ILLEGAL_TRANSITION:" + event.id());
        }
    }

    private static boolean settlement(EvidenceGraph graph) {
        return Set.of("58", "59").contains(graph.timeline.getFirst().output().getOrDefault("intakeVersion", ""))
                && graph.timeline.getFirst().schemaVersion() == EXTERNAL;
    }

    private static boolean legal(EvidenceGraph graph, Evidence e, Evidence parent) {
        boolean same = e.agentId().equals(parent.agentId())
                && e.action().equals(parent.action())
                && e.delegationId() != null
                && e.delegationId().equals(parent.delegationId());
        boolean sameAttempt = same && e.attemptId().equals(parent.attemptId());
        return switch (e.eventType()) {
            case ACK ->
                e.schemaVersion() == EXTERNAL
                        && Set.of(ACCEPT, RETRY).contains(parent.eventType())
                        && e.attemptId().equals(parent.attemptId())
                        && "Orchestrator".equals(e.agentId());
            case RUN_END ->
                e.schemaVersion() == EXTERNAL && parent.eventType() == AUTHORIZE && "Orchestrator".equals(e.agentId());
            case AUTHORIZE ->
                parent.eventType() == ROOT
                        && e.sourceType() == Source.USER_CONFIRMED
                        && e.authorizationId() != null
                        && "User".equals(e.agentId());
            case DELEGATE -> {
                var grants = graph.sources(e, AUTHORIZATION);
                yield e.delegationId() != null
                        && grants.size() == 1
                        && grants.getFirst().eventType() == AUTHORIZE
                        && grants.getFirst().authorizationId().equals(e.authorizationId())
                        && (Set.of(AUTHORIZE, DECISION, REPLAN, RETURN, EXEC_RESULT)
                                        .contains(parent.eventType())
                                || settlement(graph)
                                        && parent.eventType() == EXEC_REQ
                                        && ("59"
                                                                .equals(graph.timeline
                                                                        .getFirst()
                                                                        .output()
                                                                        .get("intakeVersion"))
                                                        ? "Calendar"
                                                        : "Merchant")
                                                .equals(e.agentId()));
            }
            case ACCEPT -> sameAttempt && parent.eventType() == DELEGATE;
            case INGEST, FAILURE -> sameAttempt && Set.of(ACCEPT, RETRY).contains(parent.eventType());
            case DECISION -> sameAttempt && parent.eventType() == ACCEPT;
            case RETURN -> sameAttempt && Set.of(INGEST, DECISION).contains(parent.eventType());
            case EXEC_REQ -> sameAttempt && parent.eventType() == ACCEPT;
            case PAYMENT_CONFIRM ->
                settlement(graph)
                        && parent.eventType() == EXEC_REQ
                        && "PAY".equals(parent.action())
                        && "User".equals(e.agentId())
                        && e.sourceType() == Source.USER_CONFIRMED
                        && parent.requestHash().equals(e.input().get("requestHash"))
                        && parent.output().equals(e.output());
            case VERDICT ->
                settlement(graph)
                        ? parent.eventType() == EXEC_REQ
                                && "Platform".equals(e.agentId())
                                && e.action().equals(parent.action())
                                && parent.requestHash().equals(e.input().get("requestHash"))
                        : e.attemptId().equals(parent.attemptId())
                                && "Gateway".equals(e.agentId())
                                && parent.eventType() == EXEC_REQ
                                && e.action().equals(parent.action())
                                && parent.requestHash().equals(e.output().get("requestHash"))
                                && (e.schemaVersion() == 1
                                        || parent.requestHash().equals(e.input().get("requestHash")));
            case EXEC_RESULT ->
                settlement(graph)
                        ? parent.eventType() == VERDICT
                                && "TRUSTED".equals(parent.output().get("value"))
                                && e.action().equals(parent.action())
                                && ("59"
                                                        .equals(graph.timeline
                                                                .getFirst()
                                                                .output()
                                                                .get("intakeVersion"))
                                                ? "Calendar"
                                                : "Merchant")
                                        .equals(e.agentId())
                                && e.attemptId().equals(parent.attemptId())
                                && graph.sources(e, Relation.DATA)
                                        .equals(List.of(graph.nodes.get(parent.parentEventId())))
                        : e.attemptId().equals(parent.attemptId())
                                && "Gateway".equals(e.agentId())
                                && parent.eventType() == VERDICT
                                && (e.schemaVersion() == 1
                                        || Objects.equals(
                                                parent.output().get("decisionId"),
                                                e.input().get("decisionId")))
                                && graph.sources(e, Relation.DATA).size() == 1
                                && graph.sources(e, Relation.DATA)
                                        .getFirst()
                                        .id()
                                        .equals(parent.parentEventId())
                                && "ALLOW".equals(parent.output().get("decision"))
                                && e.action().equals(parent.action());
            case RETRY ->
                same
                        && !sameAttempt
                        && (parent.eventType() == FAILURE
                                || e.schemaVersion() == EXTERNAL
                                        && "SEARCH".equals(e.action())
                                        && parent.eventType() == DELEGATE)
                        && graph.sources(e, RETRY_OF).equals(List.of(parent));
            case REPLAN ->
                sameAttempt
                        && parent.eventType() == DECISION
                        && graph.sources(e, REPLAN_OF).equals(List.of(parent));
            case REVOKE, CANCEL -> "Gateway".equals(e.agentId());
            default -> false;
        };
    }
}
