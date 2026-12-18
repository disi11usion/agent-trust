package com.agenttrust.evidence;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Relation.AUTHORIZATION;
import static com.agenttrust.evidence.Evidence.Relation.INVOCATION;
import static com.agenttrust.evidence.Evidence.Relation.REPLAN_OF;
import static com.agenttrust.evidence.Evidence.Relation.RETRY_OF;

import java.util.*;

public final class EvidenceGraph {
    public final List<Evidence> timeline;
    public final List<Edge> edges;
    public final Map<UUID, Evidence> nodes = new LinkedHashMap<>();
    public final Map<UUID, List<Edge>> incoming = new HashMap<>();
    public final Set<UUID> ancestors = new LinkedHashSet<>();
    public final Set<String> errors = new LinkedHashSet<>();

    public EvidenceGraph(UUID task, UUID current, List<Evidence> events, List<Edge> links) {
        timeline = List.copyOf(events);
        edges = List.copyOf(links);
        if (events.size() > 1024 || links.size() > 4096) {
            errors.add("GRAPH_LIMIT");
            return;
        }
        for (Evidence event : events) {
            if (!task.equals(event.taskId()) || nodes.put(event.id(), event) != null) errors.add("INVALID_NODE");
        }
        Set<Edge> seen = new HashSet<>();
        for (Edge edge : links) {
            if (!seen.add(edge)) errors.add("DUPLICATE_EDGE");
            if (!nodes.containsKey(edge.eventId()) || !nodes.containsKey(edge.upstreamId())) {
                errors.add("MISSING_ENDPOINT:" + edge.upstreamId());
                continue;
            }
            incoming.computeIfAbsent(edge.eventId(), _ -> new ArrayList<>()).add(edge);
        }
        if (!nodes.containsKey(current)) {
            errors.add("MISSING_CURRENT");
            return;
        }
        validate();
    }

    // A verified graph is topologically ordered. The prefix shares only immutable records.
    private EvidenceGraph(EvidenceGraph full, int count) {
        timeline = List.copyOf(full.timeline.subList(0, count));
        for (var e : timeline) {
            nodes.put(e.id(), e);
            incoming.put(e.id(), List.copyOf(full.dependencies(e.id())));
        }
        edges = full.edges.stream()
                .filter(edge -> nodes.containsKey(edge.eventId()))
                .toList();
    }

    public EvidenceGraph prefix(Evidence target) {
        int count = Math.toIntExact(target.eventNo());
        return count == timeline.size() ? this : new EvidenceGraph(this, count);
    }

    public void trace(UUID current) {
        ancestors.clear();
        if (!nodes.containsKey(current)) return;
        var queue = new ArrayDeque<UUID>();
        queue.add(current);
        while (!queue.isEmpty()) {
            UUID next = queue.remove();
            if (ancestors.add(next)) dependencies(next).forEach(edge -> queue.add(edge.upstreamId()));
        }
    }

    public List<Edge> dependencies(UUID id) {
        return incoming.getOrDefault(id, List.of());
    }

    public List<Evidence> sources(Evidence node, Relation relation) {
        return dependencies(node.id()).stream()
                .filter(edge -> edge.kind() == relation)
                .map(edge -> nodes.get(edge.upstreamId()))
                .toList();
    }

    private void validate() {
        Evidence root = timeline.getFirst();
        if (root.eventType() != ROOT) errors.add("WRONG_ROOT");
        Map<UUID, Integer> depths = new HashMap<>();
        var attempts = new HashSet<UUID>();
        var delegates = new HashSet<UUID>();
        var accepted = new HashSet<UUID>();
        var completed = new HashSet<UUID>();
        var triggers = new HashSet<UUID>();
        Evidence grant = null;
        Evidence previous = null;
        for (Evidence event : timeline) {
            if (event.eventType() == AUTHORIZE) {
                if (grant == null
                        ? !Integer.valueOf(1).equals(event.authorizationVersion())
                        : previous.eventType() != REVOKE
                                || event.authorizationVersion() != grant.authorizationVersion() + 1) {
                    errors.add("INVALID_GRANT_SEQUENCE");
                }
                grant = event;
            } else if (event.eventType() != ROOT
                    && (grant == null
                            || !Objects.equals(grant.authorizationId(), event.authorizationId())
                            || !Objects.equals(grant.authorizationVersion(), event.authorizationVersion()))) {
                errors.add("STALE_GRANT");
            }
            previous = event;
            if (!root.id().equals(event.rootEventId())
                    || event.eventNo() != depths.size() + 1L
                    || (event.schemaVersion() != 1 && event.schemaVersion() != SCHEMA)
                    || event.schemaVersion() != root.schemaVersion()
                    || !(event.eventType() == FAILURE ? "FAILED" : "SUCCESS").equals(event.status())) {
                errors.add("INVALID_SEQUENCE:" + event.id());
            }
            int depth = 1;
            for (Edge edge : dependencies(event.id())) {
                var upstream = nodes.get(edge.upstreamId());
                if (upstream.eventNo() >= event.eventNo()) errors.add("CYCLE_OR_FORWARD_EDGE");
                if (!(event.eventType() == AUTHORIZE && upstream.eventType() == ROOT)
                        && !Objects.equals(event.authorizationVersion(), upstream.authorizationVersion())) {
                    errors.add("VERSION_MISMATCH");
                }
                depth = Math.max(depth, depths.getOrDefault(upstream.id(), 0) + 1);
            }
            depths.put(event.id(), depth);
            if (depth > 64) errors.add("DEPTH_LIMIT");
            var callers = sources(event, INVOCATION);
            if (event.eventType() == ROOT) {
                if (event != root
                        || event.parentEventId() != null
                        || !dependencies(event.id()).isEmpty()
                        || event.authorizationId() != null
                        || !"User".equals(event.agentId())) errors.add("INVALID_ROOT");
                continue;
            }
            if (callers.size() != 1 || !callers.getFirst().id().equals(event.parentEventId())) {
                errors.add("MISSING_CALLER:" + event.id());
                continue;
            }
            var parent = callers.getFirst();
            if (event.schemaVersion() == SCHEMA
                    && (!parent.agentId().equals(event.input().get("caller"))
                            || !parent.id().toString().equals(event.input().get("from"))))
                errors.add("INVALID_CONTEXT:" + event.id());
            if (event.eventType() == DELEGATE && !delegates.add(event.delegationId())
                    || (event.eventType() == DELEGATE || event.eventType() == RETRY) && !attempts.add(event.attemptId())
                    || event.eventType() == ACCEPT && !accepted.add(event.attemptId())
                    || Set.of(FAILURE, RETURN, EXEC_REQ).contains(event.eventType())
                            && !completed.add(event.attemptId())
                    || event.eventType() == RETRY && !triggers.add(parent.id()))
                errors.add("REUSED_CALL:" + event.id());
            for (var edge : dependencies(event.id())) {
                boolean valid = switch (edge.kind()) {
                    case AUTHORIZATION -> event.eventType() == DELEGATE;
                    case RETRY_OF -> event.eventType() == RETRY;
                    case REPLAN_OF -> event.eventType() == REPLAN;
                    case DECISION -> event.eventType() == DECISION;
                    case DATA ->
                        Set.of(RETURN, DECISION, EXEC_REQ, EXEC_RESULT, REPLAN).contains(event.eventType())
                                || event.eventType() == FAILURE
                                        && nodes.get(edge.upstreamId()).eventType() == RETURN;
                    case INVOCATION -> true;
                };
                if (!valid) errors.add("ILLEGAL_RELATION:" + event.id());
            }
            if (!legal(event, parent)) errors.add("ILLEGAL_TRANSITION:" + event.id());
        }
    }

    private boolean legal(Evidence e, Evidence parent) {
        boolean same = e.agentId().equals(parent.agentId())
                && e.action().equals(parent.action())
                && e.delegationId() != null
                && e.delegationId().equals(parent.delegationId());
        boolean sameAttempt = same && e.attemptId().equals(parent.attemptId());
        return switch (e.eventType()) {
            case AUTHORIZE ->
                parent.eventType() == ROOT
                        && e.sourceType() == Source.USER_CONFIRMED
                        && e.authorizationId() != null
                        && "User".equals(e.agentId());
            case DELEGATE -> {
                var grants = sources(e, AUTHORIZATION);
                yield e.delegationId() != null
                        && grants.size() == 1
                        && grants.getFirst().eventType() == AUTHORIZE
                        && grants.getFirst().authorizationId().equals(e.authorizationId())
                        && Set.of(AUTHORIZE, DECISION, REPLAN, RETURN, EXEC_RESULT)
                                .contains(parent.eventType());
            }
            case ACCEPT -> sameAttempt && parent.eventType() == DELEGATE;
            case INGEST, FAILURE -> sameAttempt && Set.of(ACCEPT, RETRY).contains(parent.eventType());
            case DECISION -> sameAttempt && parent.eventType() == ACCEPT;
            case RETURN -> sameAttempt && Set.of(INGEST, DECISION).contains(parent.eventType());
            case EXEC_REQ -> sameAttempt && parent.eventType() == ACCEPT;
            case VERDICT ->
                e.attemptId().equals(parent.attemptId())
                        && "Gateway".equals(e.agentId())
                        && parent.eventType() == EXEC_REQ
                        && e.action().equals(parent.action())
                        && parent.requestHash().equals(e.output().get("requestHash"))
                        && (e.schemaVersion() == 1
                                || parent.requestHash().equals(e.input().get("requestHash")));
            case EXEC_RESULT ->
                e.attemptId().equals(parent.attemptId())
                        && "Gateway".equals(e.agentId())
                        && parent.eventType() == VERDICT
                        && (e.schemaVersion() == 1
                                || Objects.equals(
                                        parent.output().get("decisionId"),
                                        e.input().get("decisionId")))
                        && sources(e, Relation.DATA).size() == 1
                        && sources(e, Relation.DATA).getFirst().id().equals(parent.parentEventId())
                        && "ALLOW".equals(parent.output().get("decision"))
                        && e.action().equals(parent.action());
            case RETRY ->
                same
                        && !sameAttempt
                        && parent.eventType() == FAILURE
                        && sources(e, RETRY_OF).equals(List.of(parent));
            case REPLAN ->
                sameAttempt
                        && parent.eventType() == DECISION
                        && sources(e, REPLAN_OF).equals(List.of(parent));
            case REVOKE, CANCEL -> "Gateway".equals(e.agentId());
            default -> false;
        };
    }
}
