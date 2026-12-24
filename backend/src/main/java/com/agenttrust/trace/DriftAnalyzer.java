package com.agenttrust.trace;

import static com.agenttrust.protocol.Wire.*;
import static com.agenttrust.trace.DriftAnalysis.*;
import static com.agenttrust.trace.FieldGraph.*;

import com.agenttrust.ledger.TaskHistory;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import com.agenttrust.protocol.Registry;
import java.util.*;
import tools.jackson.databind.JsonNode;

/** One analysis per event report, scoped to the focus or a field explicitly selected in that report. */
final class DriftAnalyzer {
    private final TaskHistory h;
    private final FieldGraph fields;
    private final DriftGraph graph;
    private final DriftEvidence evidence;
    private final Map<UUID, JsonNode> rows = new LinkedHashMap<>();
    private final Set<UUID> calls = new LinkedHashSet<>(), executions = new LinkedHashSet<>();

    DriftAnalyzer(TaskHistory h, FieldGraph fields, List<JsonNode> events) {
        this.h = h;
        this.fields = fields;
        graph = new DriftGraph(fields);
        evidence = new DriftEvidence(h);
        for (var row : events) rows.put(id(row, "id"), row);
    }

    DriftAnalysis analyze(BackwardTrace trace, JsonNode context, UUID fieldEvent, String field) {
        var focus = h.byId().get(trace.focusEventId());
        var request = context.hasNonNull("executionRequestEventId") ? id(context, "executionRequestEventId") : null;
        var root = field != null
                ? h.byId().get(fieldEvent == null ? focus.id() : fieldEvent)
                : focus.type().matches("VERDICT|ACCEPT") && request != null
                        ? h.byId().get(request)
                        : focus;
        Integer version = root.event().authorizationVersion();
        if (field == null && context.hasNonNull("authorizationVersion"))
            version = Math.toIntExact(num(context, "authorizationVersion"));
        var roots = graph.nodes.values().stream()
                .filter(n -> n.eventId().equals(root.id())
                        && n.position() == Position.OUTPUT
                        && (field == null || n.field().equals(field)))
                .map(Node::id)
                .toList();
        var order = graph.upstream(roots);
        var scope = new HashSet<>(order);
        var changes = new LinkedHashMap<Edge, List<Observation>>();
        var path = new LinkedHashSet<String>();
        for (var target : order) {
            for (var edge : graph.incoming.getOrDefault(target, List.of())) {
                if (edge.meaning() == Meaning.CANDIDATE) continue;
                var source = graph.nodes.get(edge.source());
                var found = evidence.compare(edge, source, graph.nodes.get(target));
                if (!found.isEmpty()) {
                    changes.put(edge, found);
                    path.add(edge.source());
                    path.add(target);
                }
            }
        }
        var frontier = graph.frontier(order, changes);
        var first = frontier.first();
        var observations = new ArrayList<Observation>();
        changes.values().forEach(observations::addAll);
        var callOnly = new ArrayList<CallDifference>();
        if (field == null) {
            var relevant = new HashSet<>(trace.ancestorEventIds());
            relevant.add(focus.id());
            var executor = context.hasNonNull("callEventId") ? id(context, "callEventId") : null;
            registrationDifferences(relevant, executor, request, observations, frontier, callOnly, path);
        }
        var affected = graph.downstream(changes.values());
        for (var o : observations) calls.add(o.callEventId());
        for (var impact : affected) {
            var node = graph.nodes.get(impact.nodeId());
            var result = h.byId().get(node.eventId());
            Registry.guard(version != null && result.version(version), 422, "UNTRUSTED_EVIDENCE");
            if (scope.contains(node.id())) path.add(node.id());
            calls.add(h.inspections().get(result.id()).call().id());
            if (result.type().equals("EXEC_REQ")) executions.add(result.id());
        }
        // Other execution attempts remain on EXEC_REQ.application, not in the confirmed propagation set.
        boolean reasonOnly = observations.isEmpty()
                && field == null
                && (driftVerdict(focus)
                        || focus.type().equals("EXEC_REQ")
                                && request != null
                                && h.bindings().latest(request) != null
                                && driftVerdict(h.byId().get(h.bindings().latest(request))));
        return new DriftAnalysis(
                focus.id(),
                field == null ? request : fieldRequest(root),
                version,
                roots,
                List.copyOf(first),
                List.copyOf(observations),
                List.copyOf(path),
                affected,
                List.copyOf(calls),
                List.copyOf(executions),
                List.copyOf(callOnly),
                fields.issues().stream().filter(i -> scope.contains(i.target())).toList(),
                reasonOnly);
    }

    private UUID fieldRequest(Stored root) {
        return switch (root.type()) {
            case "EXEC_REQ" -> root.id();
            case "EXEC_RESULT" -> h.bindings().receipt(root.id()).requestEventId();
            default -> null;
        };
    }

    private static boolean driftVerdict(Stored s) {
        return s.type().equals("VERDICT")
                && "PARAMETER_DRIFT".equals(str(s.event().output(), "reasonCode"));
    }

    // Retain unused transfers as registration facts, never as confirmed result dependencies.
    private void registrationDifferences(
            Set<UUID> relevant,
            UUID executor,
            UUID request,
            List<Observation> observations,
            DriftGraph.Frontier frontier,
            List<CallDifference> other,
            Set<String> path) {
        var linked = new HashSet<CallDifference>();
        for (var o : observations) linked.add(new CallDifference(o.callEventId(), o.sourceEventId(), o.sourceField()));
        for (var entry : rows.entrySet()) {
            var id = entry.getKey();
            if (!relevant.contains(id)) continue;
            for (var difference : entry.getValue().path("differences")) {
                var ref = new CallDifference(id, id(difference, "event"), str(difference, "field"));
                if (linked.contains(ref)) continue;
                var source = graph.nodes.get(key(h.byId().get(ref.sourceEventId()), Position.OUTPUT, ref.field()));
                var call = h.byId().get(id);
                if (id.equals(executor)
                        && source != null
                        && source.eventId().equals(request)
                        && h.action(call).kind().equals("execute")) {
                    var observation = evidence.executionTransfer(call, source);
                    observations.add(observation);
                    if (frontier.clean().contains(source.id())) frontier.first().add(observation.id());
                    path.add(source.id());
                    executions.add(request);
                } else other.add(ref);
            }
        }
    }
}
