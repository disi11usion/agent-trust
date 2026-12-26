package com.agenttrust.trace;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.*;

/** A projection over report event IDs. Relations point downstream, including contextual links. */
record BackwardTrace(
        UUID focusEventId,
        String focusEventType,
        List<UUID> ancestorEventIds,
        List<UUID> supportingEventIds,
        List<UUID> sideBranchEventIds,
        List<Relation> relations,
        List<Gap> gaps) {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Gap(UUID eventId, String reason, UUID callEventId, UUID sourceEventId, String field, String reference) {
        Gap(UUID eventId, String reason) {
            this(eventId, reason, null, null, null, null);
        }
    }

    record Relation(UUID source, UUID target, Kind kind) {}

    enum Kind {
        REQUEST_CONTEXT,
        AUTHORIZATION,
        RUN,
        CONFIRMS,
        INVOCATION,
        RETRY_OF,
        PROVIDED,
        UNUSED,
        DATA,
        DECISION,
        SELECTED,
        EXECUTION,
        EXECUTION_BASIS,
        QUERY,
        ACKNOWLEDGEMENT,
        CONFLICT,
        DELEGATION_PARENT,
        CREDENTIAL_USED,
        INPUT_RECEIVED,
        CONTEXT_OBSERVED
    }

    /** Follow dependencies once. A credential for later work does not import the confirmed proposal. */
    static Set<UUID> upstream(UUID focus, Collection<Relation> relations) {
        var incoming = new HashMap<UUID, List<UUID>>();
        for (var edge : relations) {
            boolean follow = switch (edge.kind) {
                case PROVIDED, UNUSED, INPUT_RECEIVED, CONTEXT_OBSERVED -> false;
                case CONFIRMS -> edge.target.equals(focus);
                case REQUEST_CONTEXT,
                        AUTHORIZATION,
                        RUN,
                        INVOCATION,
                        RETRY_OF,
                        DATA,
                        DECISION,
                        SELECTED,
                        EXECUTION,
                        EXECUTION_BASIS,
                        QUERY,
                        ACKNOWLEDGEMENT,
                        CONFLICT,
                        DELEGATION_PARENT,
                        CREDENTIAL_USED -> true;
            };
            if (follow)
                incoming.computeIfAbsent(edge.target, _ -> new ArrayList<>()).add(edge.source);
        }
        var reached = new HashSet<UUID>();
        var queue = new ArrayDeque<UUID>();
        queue.add(focus);
        while (!queue.isEmpty()) {
            var id = queue.remove();
            if (reached.add(id)) queue.addAll(incoming.getOrDefault(id, List.of()));
        }
        return reached;
    }
}
