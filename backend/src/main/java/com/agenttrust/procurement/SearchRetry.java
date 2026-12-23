package com.agenttrust.procurement;

import static com.agenttrust.evidence.Evidence.Kind.*;

import com.agenttrust.evidence.*;
import java.util.*;

/** Rules 6 uses a signed failure or a silent, expired registration as the retry trigger. */
public final class SearchRetry {
    private SearchRetry() {}

    public static Evidence original(EvidenceGraph graph, Evidence trigger, long at) {
        if (trigger == null || trigger.schemaVersion() != Evidence.EXTERNAL || !"SEARCH".equals(trigger.action()))
            return null;
        if (trigger.eventType() == FAILURE) {
            if (!Set.of("TIMEOUT", "RESULT_UNKNOWN").contains(trigger.output().getOrDefault("error", ""))) return null;
            var start = graph.nodes.get(trigger.parentEventId());
            return start != null && start.eventType() == ACCEPT ? start : null;
        }
        if (trigger.eventType() != DELEGATE) return null;
        Evidence start = null;
        for (var e : graph.timeline) {
            if (!trigger.attemptId().equals(e.attemptId()) || e == trigger) continue;
            // Even an ACK without a result makes this a different gap.
            if (e.eventType() != ACCEPT || !trigger.id().equals(e.parentEventId()) || start != null) return null;
            start = e;
        }
        return start != null && at >= Long.parseLong(start.input().get("expiresAt")) ? start : null;
    }

    public static boolean valid(EvidenceGraph graph, Evidence retry, Evidence trigger) {
        var start = original(graph, trigger, retry.occurredAt().toEpochMilli());
        if (start == null
                || !start.agentId().equals(retry.agentId())
                || !start.id().toString().equals(retry.input().get("call"))
                || !graph.sources(retry, Evidence.Relation.RETRY_OF).equals(List.of(trigger))) return false;
        for (var field : List.of("requestDigest", "planId", "merchantId", "productId", "tool", "provided", "inScope")) {
            var before = start.input().get(field);
            if (before == null || !before.equals(retry.input().get(field))) return false;
        }
        return "true".equals(start.input().get("inScope"));
    }
}
