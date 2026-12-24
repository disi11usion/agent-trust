package com.agenttrust.remote;

import static com.agenttrust.remote.DriftAnalysis.*;
import static com.agenttrust.remote.FieldGraph.*;
import static com.agenttrust.remote.FieldProvenance.Transfer.*;
import static com.agenttrust.remote.Registry.guard;

import java.util.*;

/** Graph algorithms operate only on verified field references. No comparisons on redacted text. */
final class DriftGraph {
    final Map<String, Node> nodes = new LinkedHashMap<>();
    final Map<String, List<Edge>> incoming = new HashMap<>(), outgoing = new HashMap<>();

    DriftGraph(FieldGraph graph) {
        for (var n : graph.nodes()) nodes.put(n.id(), n);
        for (var edge : graph.edges()) {
            incoming.computeIfAbsent(edge.target(), _ -> new ArrayList<>()).add(edge);
            outgoing.computeIfAbsent(edge.source(), _ -> new ArrayList<>()).add(edge);
        }
    }

    // Count all uses before expanding a shared source. Candidate edges are not actual inputs.
    List<String> upstream(List<String> roots) {
        var queue = new ArrayDeque<>(roots);
        var uses = new LinkedHashMap<String, Integer>();
        while (!queue.isEmpty()) {
            var id = queue.remove();
            if (uses.containsKey(id)) continue;
            uses.put(id, 0);
            for (var edge : incoming.getOrDefault(id, List.of()))
                if (edge.meaning() != Meaning.CANDIDATE) queue.add(edge.source());
        }
        for (var id : uses.keySet())
            for (var edge : incoming.getOrDefault(id, List.of()))
                if (edge.meaning() != Meaning.CANDIDATE) uses.merge(edge.source(), 1, Integer::sum);
        uses.forEach((key, count) -> {
            if (count == 0) queue.add(key);
        });
        var order = new ArrayList<String>();
        while (!queue.isEmpty()) {
            var id = queue.remove();
            order.add(id);
            for (var edge : incoming.getOrDefault(id, List.of()))
                if (edge.meaning() != Meaning.CANDIDATE && uses.merge(edge.source(), -1, Integer::sum) == 0)
                    queue.add(edge.source());
        }
        guard(order.size() == uses.size(), 422, "UNTRUSTED_EVIDENCE");
        return order.reversed();
    }

    // One clean prefix is sufficient: other branches may already contain their own first differences.
    record Frontier(Set<String> first, Set<String> clean) {}

    Frontier frontier(List<String> order, Map<Edge, List<Observation>> changes) {
        var clean = new HashSet<String>();
        var first = new LinkedHashSet<String>();
        for (var id : order) {
            boolean hasParent = false;
            for (var edge : incoming.getOrDefault(id, List.of())) {
                if (edge.meaning() == Meaning.CANDIDATE) continue;
                hasParent = true;
                if (!clean.contains(edge.source())) continue;
                var onEdge = changes.get(edge);
                if (onEdge == null) clean.add(id);
                else first.add(onEdge.getFirst().id());
            }
            if (!hasParent) clean.add(id);
        }
        return new Frontier(first, clean);
    }

    /** A transfer is local to its receiving call. Never start on the shared original input. */
    List<Impact> downstream(Collection<List<Observation>> changes) {
        var work = new ArrayDeque<Impact>();
        for (var list : changes)
            for (var o : list) {
                // When the result changed again it starts its own chain. The transferred
                // value cannot be said to have reached this result unchanged.
                if (o.outcome() == Outcome.CHANGED_AGAIN && o.stage() == Stage.TRANSFER) continue;
                Mode mode = switch (o.outcome()) {
                    case COMPUTED -> Mode.DECLARED;
                    case RESTORED, REGISTRATION_ONLY -> Mode.INTERRUPTED;
                    case CHANGED_AGAIN, CHANGED -> Mode.CHANGED;
                    case REPEATED -> Mode.VALUE;
                };
                if (o.targetNodeId() != null) work.add(new Impact(o.targetNodeId(), mode));
            }
        var seen = new LinkedHashSet<Impact>();
        while (!work.isEmpty()) {
            var at = work.remove();
            if (!seen.add(at) || at.mode() == Mode.INTERRUPTED) continue;
            for (var e : outgoing.getOrDefault(at.nodeId(), List.of())) {
                var mode = e.transfer() == MISSING || e.transfer() == DRIFT
                        ? Mode.INTERRUPTED
                        : switch (e.meaning()) {
                            case MATCHED -> at.mode() == Mode.CHANGED ? Mode.VALUE : at.mode();
                            case DECLARED -> Mode.DECLARED;
                            case EXPECTED, CANDIDATE -> Mode.INTERRUPTED;
                        };
                work.add(new Impact(e.target(), mode));
            }
        }
        return List.copyOf(seen);
    }
}
