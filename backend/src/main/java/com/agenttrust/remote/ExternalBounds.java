package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.remote.IntakeProtocol.check;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.evidence.*;

/** Check the exact persisted event group before its transaction can commit. */
final class ExternalBounds {
    private static final int LIMIT = 256;

    private ExternalBounds() {}

    // Minimum fresh evidence: plan, one search per merchant, comparison, order proposal and run end.
    static boolean canReplace(long size, String required) {
        int offers = "A,B".equals(required) ? 2 : "A,B,C".equals(required) ? 3 : 0;
        int minimum = 4 + 5 * offers + 5 + 4 + 1;
        return offers > 0 && fits(size + minimum, 1);
    }

    // Keep REVOKE, AUTHORIZE and a final REVOKE available without reducing the first run's limit.
    private static boolean fits(long size, int version) {
        return size + (version == 1 ? 3 : 1) <= LIMIT;
    }

    static void message(EvidenceRepository store, Evidence tail, Evidence root) {
        boolean capacity =
                Permit.managed(root) ? fits(tail.eventNo(), tail.authorizationVersion()) : tail.eventNo() <= LIMIT;
        check(capacity, 429, "EVENT_LIMIT");
        var graph = read(store, tail);
        check(!graph.errors.contains("DEPTH_LIMIT"), 429, "DEPTH_LIMIT");
        check(graph.errors.isEmpty(), 409, "HISTORY");
        if (Permit.settlement(root)) {
            check(fits(tail.eventNo() + reserved(graph), tail.authorizationVersion()), 429, "EVENT_LIMIT");
            if (tail.eventType() == VERDICT && "TRUSTED".equals(tail.output().get("value"))) {
                var depths = new java.util.HashMap<java.util.UUID, Integer>();
                for (var node : graph.timeline) {
                    int depth = 1;
                    for (var edge : graph.dependencies(node.id()))
                        depth = Math.max(depth, depths.get(edge.upstreamId()) + 1);
                    depths.put(node.id(), depth);
                }
                check(depths.get(tail.id()) < 64, 429, "DEPTH_LIMIT");
            }
        }
    }

    static int reserved(EvidenceGraph graph) {
        var pending = new java.util.HashSet<java.util.UUID>();
        var observed = new java.util.HashSet<java.util.UUID>();
        for (var e : graph.timeline) {
            if (e.eventType() == VERDICT && "TRUSTED".equals(e.output().get("value"))) pending.add(e.parentEventId());
            if (e.eventType() == EXEC_RESULT)
                observed.add(graph.nodes.get(e.parentEventId()).parentEventId());
        }
        pending.removeAll(observed);
        return pending.size();
    }

    static void receipt(EvidenceRepository store, Evidence result) {
        var graph = read(store, result);
        check(graph.errors.isEmpty() && result.eventNo() + reserved(graph) <= LIMIT, 409, "HISTORY");
    }

    static void user(EvidenceRepository store, Evidence tail) {
        require(
                tail.eventType() == REVOKE
                        ? tail.eventNo() <= LIMIT
                        : fits(tail.eventNo(), tail.authorizationVersion()));
        var graph = read(store, tail);
        require(graph.errors.isEmpty()
                && tail.eventNo() + reserved(graph) + (tail.eventType() == REVOKE ? 0 : 1) <= LIMIT);
    }

    private static EvidenceGraph read(EvidenceRepository store, Evidence tail) {
        var task = tail.taskId();
        return new EvidenceGraph(
                task, tail.id(), store.events(task, Long.MAX_VALUE), store.edges(task, Long.MAX_VALUE));
    }
}
