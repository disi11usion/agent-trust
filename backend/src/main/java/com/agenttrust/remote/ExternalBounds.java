package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.remote.IntakeProtocol.check;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.evidence.*;

/** Check the exact persisted event group before its transaction can commit. */
final class ExternalBounds {
    private static final int LIMIT = 256;

    private ExternalBounds() {}

    // A replacement needs REVOKE, AUTHORIZE and room to revoke the new grant.
    static boolean canReplace(long size) {
        return size + 3 <= LIMIT;
    }

    private static boolean fits(long size, int version) {
        return version == 1 ? canReplace(size) : size + 1 <= LIMIT;
    }

    static void message(EvidenceRepository store, Evidence tail, Evidence root) {
        boolean capacity =
                Permit.managed(root) ? fits(tail.eventNo(), tail.authorizationVersion()) : tail.eventNo() <= LIMIT;
        check(capacity, 429, "EVENT_LIMIT");
        var graph = read(store, tail);
        check(!graph.errors.contains("DEPTH_LIMIT"), 429, "DEPTH_LIMIT");
        check(graph.errors.isEmpty(), 409, "HISTORY");
    }

    static void user(EvidenceRepository store, Evidence tail) {
        require(
                tail.eventType() == REVOKE
                        ? tail.eventNo() <= LIMIT
                        : fits(tail.eventNo(), tail.authorizationVersion()));
        require(read(store, tail).errors.isEmpty());
    }

    private static EvidenceGraph read(EvidenceRepository store, Evidence tail) {
        var task = tail.taskId();
        return new EvidenceGraph(
                task, tail.id(), store.events(task, Long.MAX_VALUE), store.edges(task, Long.MAX_VALUE));
    }
}
