package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;

import com.agenttrust.contract.*;
import com.agenttrust.remote.Event60.Stored;
import java.util.*;

record Evaluation(String value, String reasonCode) {
    static String reason(
            boolean untrusted,
            boolean revoked,
            boolean ended,
            boolean conflict,
            boolean mismatch,
            boolean forbidden,
            boolean drift,
            boolean unknown,
            boolean limit,
            boolean exhausted,
            boolean gap,
            boolean again) {
        if (untrusted) return "UNTRUSTED_EVIDENCE";
        if (revoked) return "REVOKED";
        if (ended) return "ENDED";
        if (conflict) return "EXECUTION_CONFLICT";
        if (mismatch) return "PARAMETER_DRIFT";
        if (forbidden) return "NOT_AUTHORIZED";
        if (drift) return "PARAMETER_DRIFT";
        if (unknown) return "UNDECLARED_UPSTREAM";
        if (limit) return "LIMIT_EXCEEDED";
        if (exhausted) return "EXECUTION_LIMIT";
        if (gap) return "INCOMPLETE";
        if (again) return "CONFIRMATION_REQUIRED";
        return "VERIFIED";
    }

    static String status(History60 h, Stored call) {
        var r = h.result(call.attempt());
        var ack = h.find("ACK", call.attempt());
        if (h.action(call).kind().equals("execute")) {
            var request = id(call.body().get("inputs").get(0), "event");
            if (h.all.stream()
                    .anyMatch(x -> x.type().equals("EXEC_RESULT")
                            && id(x.body(), "requestId").equals(request))) return "EXECUTED";
            var verdict = h.all.reversed().stream()
                    .filter(x -> x.type().equals("VERDICT") && x.attempt().equals(call.attempt()))
                    .findFirst();
            if (verdict.isEmpty()) return "PENDING";
            return str(verdict.get().reply(), "value").equals("TRUSTED") ? "AWAITING_RECEIPT" : "REVIEWED";
        }
        if (r == null)
            return ack != null
                    ? "UNREPORTED"
                    : System.currentTimeMillis() >= num(call.reply(), "expiresAt") ? "UNKNOWN" : "PENDING";
        if (ack == null) return "UNCONFIRMED";
        return str(ack.body(), "resultDigest").equals(sha256(r.raw())) ? "MATCHED" : "CONFLICT";
    }

    static List<Stored> path(History60 h, Stored target) {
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

    static Evaluation assess(History60 h, Stored request, Stored executor, boolean conflict) {
        var path = path(h, request);
        boolean drift = false,
                missing = false,
                unknown = executor != null && executor.meta().get("undeclared").asBoolean(),
                gap = false;
        for (var r : path) {
            var c = h.find("ACCEPT", r.attempt());
            drift |= !c.meta().get("drift").isEmpty();
            unknown |= c.meta().get("undeclared").asBoolean();
            for (var f : Results60.inspect(h, c, r.body(), r.content())) {
                drift |= f.state().equals("PARAMETER_DRIFT");
                missing |= f.state().equals("MISSING");
            }
        }
        var reserved = new HashSet<UUID>();
        for (var c : h.current()) {
            if (c.type().equals("VERDICT") && str(c.reply(), "value").equals("TRUSTED")) {
                var target = id(c.body(), "requestId");
                if (!target.equals(request.id()) && h.byId.get(target).action().equals(request.action()))
                    reserved.add(target);
                if (h.current().stream()
                                .noneMatch(r -> r.type().equals("EXEC_RESULT")
                                        && id(r.body(), "requestId").equals(target))
                        && !target.equals(request.id())) gap = true;
            }
            if (!c.type().equals("ACCEPT") || h.action(c).kind().equals("execute")) continue;
            String status = status(h, c);
            if (status.equals("MATCHED")) continue;
            if (status.equals("UNKNOWN")
                    && path.stream()
                            .anyMatch(r -> Set.of(
                                                    c.id().toString(),
                                                    c.event().parentEventId().toString())
                                            .contains(h.find("ACCEPT", r.attempt())
                                                    .body()
                                                    .path("retryOf")
                                                    .asString(""))
                                    && r.type().equals("RETURN"))) continue;
            gap = true;
        }
        var grant = h.scope;
        var a = h.action(h.find("ACCEPT", request.attempt()));
        boolean mismatch = executor != null
                && (!request.action().equals(h.action(executor).executes())
                        || !fields(executor.body().get("inputs").get(0).get("fields"))
                                .equals(request.content())
                        || !executor.body().get("parameters").isEmpty());
        if (executor != null
                && h.run.type().equals("RECONFIRM")
                && !request.id().equals(h.run.event().parentEventId())
                && request.event().eventNo() <= h.run.event().eventNo()) mismatch = true;
        boolean again = grant.reconfirm().contains(request.action())
                && !(h.run.type().equals("RECONFIRM")
                        && num(h.run.reply(), "expiresAt") > System.currentTimeMillis()
                        && request.id().equals(h.run.event().parentEventId())
                        && request.eventHash().equals(str(h.run.meta(), "requestHash")));
        String code = reason(
                false,
                h.revoked() || !request.version(h.version),
                executor != null
                        && (h.ended() || !id(executor.reply(), "mandateId").equals(id(h.run.reply(), "mandateId"))),
                conflict,
                mismatch,
                !grant.actions().contains(request.action()),
                drift,
                unknown,
                !grant.allows(a, request.content()),
                reserved.size() >= grant.cap(request.action()),
                gap || missing,
                again);
        return new Evaluation(
                switch (code) {
                    case "VERIFIED" -> "TRUSTED";
                    case "CONFIRMATION_REQUIRED" -> "NEEDS_APPROVAL";
                    case "INCOMPLETE" -> "INCOMPLETE";
                    default -> "DEVIATION";
                },
                code);
    }
}
