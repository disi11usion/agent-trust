package com.agenttrust.ledger;

import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;

public record Evaluation(String value, String reasonCode) {
    public static boolean unresolved(String state) {
        return !state.matches("MATCHED|EXECUTED|REQUEST_RECEIPTED|REVIEWED");
    }

    public static String status(TaskHistory h, Stored call, long at) {
        var r = h.result(call.attempt());
        var ack = h.find("ACK", call.attempt());
        if (h.action(call).kind().equals("execute")) {
            var request = id(call.body().get("inputs").get(0), "event");
            var receipt = h.execution(request);
            if (receipt != null) return receipt.attempt().equals(call.attempt()) ? "EXECUTED" : "REQUEST_RECEIPTED";
            // A later refusal cannot account for a receipt still owed on an earlier trusted reply.
            boolean queried = false;
            for (var v : h.all) {
                if (!v.type().equals("VERDICT") || !v.attempt().equals(call.attempt())) continue;
                if (str(v.reply(), "value").equals("TRUSTED")) return "AWAITING_RECEIPT";
                queried = true;
            }
            return queried ? "REVIEWED" : "PENDING";
        }
        if (r == null) return ack != null ? "UNREPORTED" : at >= num(call.reply(), "expiresAt") ? "UNKNOWN" : "PENDING";
        if (ack == null) return "UNCONFIRMED";
        return str(ack.body(), "resultDigest").equals(sha256(r.raw())) ? "MATCHED" : "CONFLICT";
    }

    public static List<Stored> path(TaskHistory h, Stored target) {
        var seen = new LinkedHashSet<Stored>();
        var queue = new ArrayDeque<Stored>();
        queue.add(target);
        while (!queue.isEmpty()) {
            var r = queue.remove();
            if (!seen.add(r)) continue;
            for (var k : r.meta().path("used")) queue.add(h.byId.get(UUID.fromString(k.asString())));
        }
        return List.copyOf(seen);
    }

    public static Evaluation assess(TaskHistory h, Stored request, Stored executor) {
        return evaluate(h, request, executor, System.currentTimeMillis()).outcome();
    }

    public static Decision evaluate(TaskHistory h, Stored request, Stored executor, long at) {
        return new DecisionEngine(h, request, executor, at).evaluate();
    }

    public record Decision(
            Evaluation outcome,
            List<String> checkedRuleIds,
            List<String> matchedRuleIds,
            List<String> skippedRuleIds,
            Set<UUID> evidenceRefs,
            Set<UUID> blockingEvidenceRefs) {}

    public static boolean explained(TaskHistory h, Stored call, List<Stored> path) {
        var starts = Set.of(call.id().toString(), call.event().parentEventId().toString());
        return path.stream()
                .anyMatch(result -> result.type().equals("RETURN")
                        && starts.contains(h.call(result).body().path("retryOf").asString("")));
    }
}
