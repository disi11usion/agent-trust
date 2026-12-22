package com.agenttrust.trace;

import static com.agenttrust.evidence.Evidence.Kind.*;

import com.agenttrust.evidence.*;
import java.util.*;

/** Match new tool starts in both directions. Pre-journal tasks have no coverage promise. */
final class ToolCoverage {
    private ToolCoverage() {}

    static void checkStarts(List<Evidence> events, List<CallStart> records, ToolScope scope) {
        var observed = new HashSet<UUID>();
        for (var start : records) observed.add(start.startEventId());
        var grants = new HashMap<UUID, Evidence>();
        for (var e : events) {
            if (e.eventType() == AUTHORIZE) grants.put(e.authorizationId(), e);
            if (e.eventType() == ACCEPT && e.input().containsKey("roleDigest") && !observed.contains(e.id()))
                throw new JournalConflict("MISSING_TOOL_START");
            if ((e.eventType() != ACCEPT && e.eventType() != RETRY)
                    || !e.input().containsKey("requestDigest")) continue;
            if (!observed.contains(e.id())) throw new JournalConflict("MISSING_TOOL_START");
            var grant = grants.get(e.authorizationId());
            if (grant == null
                    || !scope.permits(e.agentId(), e.action(), e.input(), grant.output())
                    || !ToolScope.digest(e.action(), e.input()).equals(e.input().get("requestDigest")))
                throw new JournalConflict("INVALID_TOOL_BINDING");
        }
    }

    static String status(Evidence start, Evidence terminal, EvidenceGraph graph, ToolScope scope) {
        if (terminal == null) return "UNKNOWN";
        if (terminal.eventType() == FAILURE)
            return switch (terminal.output().getOrDefault("error", "")) {
                case "RESULT_UNKNOWN" -> "UNKNOWN";
                case "TIMEOUT" -> "TIMEOUT";
                case "INVALID_TOOL_RESULT" -> "INVALID_RESULT";
                default -> "FAILED";
            };
        if (!start.input().containsKey("requestDigest")) return "LEGACY";
        var ingest = graph.nodes.get(terminal.parentEventId());
        if (terminal.eventType() != RETURN
                || ingest.eventType() != INGEST
                || !ingest.parentEventId().equals(start.id())
                || ingest.sourceType() != Evidence.Source.TRUSTED_TOOL
                        && !(com.agenttrust.remote.Ticket.remote(start)
                                && ingest.sourceType() == Evidence.Source.AGENT_GENERATED
                                && ingest.input().containsKey("envelopeDigest"))
                || !graph.sources(terminal, Evidence.Relation.DATA).equals(List.of(ingest))
                || !Objects.equals(
                        ingest.output().get(scope.subject()), start.input().get(scope.subject()))
                || !scope.boundFields().stream()
                        .allMatch(key -> Objects.equals(
                                ingest.output().get(key), start.input().get(key)))
                || !terminal.output().entrySet().containsAll(ingest.output().entrySet()))
            throw new JournalConflict("TOOL_RESULT_MISMATCH");
        return "RETURNED";
    }
}
