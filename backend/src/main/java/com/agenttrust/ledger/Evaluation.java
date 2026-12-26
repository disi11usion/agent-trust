package com.agenttrust.ledger;

import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;

public record Evaluation(String value, String reasonCode) {
    public static boolean unresolved(String state) {
        return !state.matches("MATCHED|EXECUTED|REQUEST_RECEIPTED|REVIEWED");
    }

    public static String status(TaskHistory h, Stored call) {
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
        if (r == null)
            return ack != null
                    ? "UNREPORTED"
                    : System.currentTimeMillis() >= num(call.reply(), "expiresAt") ? "UNKNOWN" : "PENDING";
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
        String code = reason(h, request, executor);
        return new Evaluation(
                switch (code) {
                    case "VERIFIED" -> "TRUSTED";
                    case "CONFIRMATION_REQUIRED" -> "NEEDS_APPROVAL";
                    case "INCOMPLETE" -> "INCOMPLETE";
                    default -> "DEVIATION";
                },
                code);
    }

    /** Checks run in a fixed order of precedence. A null executor means that nobody has asked to execute yet. */
    private static String reason(TaskHistory h, Stored request, Stored executor) {
        if (!request.version(h.version)) return "SUPERSEDED";
        var inactive = h.inactiveReason();
        if (inactive != null) return inactive;
        if (executor != null
                && (h.ended() || !id(executor.reply(), "mandateId").equals(id(h.run.reply(), "mandateId"))))
            return "ENDED";
        if (h.find("CONFLICT", request.id()) != null) return "EXECUTION_CONFLICT";
        if (executor != null && mismatched(h, request, executor)) return "PARAMETER_DRIFT";
        if (!h.scope.actions().contains(request.action())) return "NOT_AUTHORIZED";

        var path = path(h, request);
        boolean undeclared = executor != null && undeclared(executor), drift = false, missing = false;
        for (var result : path) {
            var call = h.call(result);
            undeclared |= undeclared(call);
            drift |= !call.meta().get("drift").isEmpty();
            for (var field : h.inspections.get(result.id()).findings()) {
                drift |= field.state().equals("PARAMETER_DRIFT");
                missing |= field.state().equals("MISSING");
            }
        }
        if (drift) return "PARAMETER_DRIFT";
        if (undeclared) return "UNDECLARED_UPSTREAM";
        if (!h.scope.allows(h.action(h.call(request)), request.content())) return "LIMIT_EXCEEDED";

        // A trusted conclusion occupies its slot even before the receipt arrives.
        var others = h.promised(h.current());
        others.remove(request.id());
        long taken = others.stream()
                .filter(other -> h.byId.get(other).action().equals(request.action()))
                .count();
        if (taken >= h.scope.cap(request.action())) return "EXECUTION_LIMIT";
        if (missing
                || !RequiredTransfers.missing(h, request.id()).isEmpty()
                || others.stream().anyMatch(other -> h.execution(other) == null)
                || h.current().stream().anyMatch(call -> unsettled(h, call, path))) return "INCOMPLETE";
        if (h.scope.reconfirm().contains(request.action()) && !reconfirmed(h, request)) return "CONFIRMATION_REQUIRED";
        return "VERIFIED";
    }

    private static boolean undeclared(Stored call) {
        return call.meta().get("undeclared").asBoolean();
    }

    private static boolean mismatched(TaskHistory h, Stored request, Stored executor) {
        // A reconfirmation covers its own request and later ones, never an older one.
        boolean stale = h.run.type().equals("RECONFIRM")
                && !request.id().equals(h.run.event().parentEventId())
                && request.event().eventNo() <= h.run.event().eventNo();
        var body = executor.body();
        return stale
                || !request.action().equals(h.action(executor).executes())
                || !fields(body.get("inputs").get(0).get("fields")).equals(request.content())
                || !body.get("parameters").isEmpty();
    }

    private static boolean unsettled(TaskHistory h, Stored call, List<Stored> path) {
        if (!call.type().equals("ACCEPT") || h.action(call).kind().equals("execute")) return false;
        String status = status(h, call);
        if (status.equals("MATCHED")) return false;
        // Silence is explained once a declared retry of the same call supplied the result in use.
        var starts = Set.of(call.id().toString(), call.event().parentEventId().toString());
        return !status.equals("UNKNOWN")
                || path.stream()
                        .noneMatch(result -> result.type().equals("RETURN")
                                && starts.contains(
                                        h.call(result).body().path("retryOf").asString("")));
    }

    private static boolean reconfirmed(TaskHistory h, Stored request) {
        return h.run.type().equals("RECONFIRM")
                && num(h.run.reply(), "expiresAt") > System.currentTimeMillis()
                && request.id().equals(h.run.event().parentEventId())
                && request.eventHash().equals(str(h.run.meta(), "requestHash"));
    }
}
