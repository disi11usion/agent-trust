package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;

import com.agenttrust.contract.*;
import com.agenttrust.remote.Event60.Stored;
import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

record Calls60(Mandates60 mandates, History60 h, Signed signed) {
    JsonNode n() {
        return signed.data();
    }

    static ObjectNode message(String kind, UUID key) {
        return obj("kind", kind, "messageKey", key);
    }

    void active(String actor) {
        var digest = h.catalogs.get(h.version).get(actor);
        guard(digest != null, 403, "UNKNOWN_AGENT");
        var a = mandates.manifests()
                .db()
                .sql("select raw_body from agent_manifests where agent_id=:a")
                .param("a", actor)
                .query((rs, i) -> mandates.manifests().decode(rs.getBytes(1)))
                .optional()
                .orElseThrow(() -> new Denied(403, "UNKNOWN_AGENT"));
        guard(a.expiresAt() > System.currentTimeMillis(), 403, "MANIFEST_EXPIRED");
        guard(digest.equals(a.digest()) && actor.equals(a.agentId()), 403, "CONTRACT_CHANGED");
    }

    byte[] register(UUID attempt) {
        var n = n();
        keys(n, "taskId attemptId mandate callee action parameters inputs retryOf");
        var mandate = h.run.reply();
        guard(
                Arrays.equals(h.run.response(), decode(str(n, "mandate")))
                        && signed.actor().equals(str(mandate, "audience"))
                        && !h.ended(),
                403,
                "MANDATE");
        String callee = str(n, "callee"), action = str(n, "action");
        active(callee);
        active(signed.actor());
        var a = h.contract(h.version, callee).actions().get(action);
        guard(a != null && !a.kind().equals("declare"), 403, "UNKNOWN_ACTION");
        if (a.witness() != null) active(a.witness());
        fields(n.path("parameters"));
        var inputs = n.path("inputs");
        require(inputs.isArray() && inputs.size() <= 16);
        var refs = new ArrayList<UUID>();
        var deviations = new ArrayList<String>();
        boolean undeclared = false;
        var seen = new HashSet<String>();
        for (var item : inputs) {
            keys(item, "event fields");
            var ref = id(item, "event");
            var source = h.byId.get(ref);
            guard(
                    source != null
                            && source.version(h.version)
                            && source.type().matches("RETURN|FAILURE|EXEC_RESULT|EXEC_REQ")
                            && !refs.contains(ref),
                    400,
                    "REFERENCE");
            refs.add(ref);
            var actual = fields(item.path("fields"));
            actual.forEach((k, v) -> {
                if (!v.equals(source.content().get(k))) deviations.add(ref + "." + k);
            });
            if (a.accepts() != null) {
                String outcome = source.type().equals("FAILURE") ? "failure" : "success";
                boolean repeat = !seen.add(source.action() + ":" + outcome);
                undeclared |= a.accepts().stream()
                        .noneMatch(x -> str(x, "action").equals(source.action())
                                && x.path("outcome").asString("success").equals(outcome)
                                && (!repeat || x.path("many").asBoolean(false)));
            }
        }
        boolean execute = a.kind().equals("execute");
        if (execute)
            require(refs.size() == 1 && h.byId.get(refs.getFirst()).type().equals("EXEC_REQ"));
        boolean inScope =
                !a.kind().equals("propose") && !execute || h.scope.actions().contains(execute ? a.executes() : action);
        var retry = maybe(n, "retryOf");
        guard(
                h.all.stream()
                        .noneMatch(s -> s.type().equals("ACCEPT") && s.attempt().equals(attempt)),
                409,
                "CONFLICT");
        var digest = requestDigest(n);
        if (retry != null) {
            var prior = h.byId.get(id(n, "retryOf"));
            guard(prior != null && prior.version(h.version) && a.retry() == 1, 400, "REFERENCE");
            var first = h.find("ACCEPT", prior.attempt());
            guard(
                    first != null
                            && first.action().equals(action)
                            && callee.equals(str(first.body(), "callee"))
                            && maybe(first.body(), "retryOf") == null
                            && digest.equals(requestDigest(first.body()))
                            && h.current().stream()
                                    .noneMatch(s -> s.type().equals("ACCEPT")
                                            && s.body().hasNonNull("retryOf")
                                            && h.byId.get(id(s.body(), "retryOf"))
                                                    .attempt()
                                                    .equals(first.attempt()))
                            && (prior.type().equals("FAILURE")
                                            && prior.content().get("error").matches("TIMEOUT|RESULT_UNKNOWN")
                                    || (prior == first
                                                    || prior.type().equals("DELEGATE")
                                                            && first.event()
                                                                    .parentEventId()
                                                                    .equals(prior.id()))
                                            && num(first.reply(), "expiresAt") <= System.currentTimeMillis()
                                            && h.result(prior.attempt()) == null
                                            && h.find("ACK", prior.attempt()) == null),
                    409,
                    "RETRY");
        }
        var auth = id(mandate, "authorizationId");
        var start = h.append(
                retry == null ? "DELEGATE" : "RETRY",
                signed.actor(),
                action,
                h.run.id(),
                attempt,
                obj("callee", callee, "retryOf", retry),
                obj(),
                null,
                null);
        var meta = message("call-intent", attempt);
        meta.put("undeclared", undeclared);
        meta.set("drift", JSON.valueToTree(deviations));
        meta.set("provided", JSON.valueToTree(refs));
        return h.append("ACCEPT", signed.actor(), action, start.id(), attempt, meta, obj(), signed, e -> {
                    long now = System.currentTimeMillis(),
                            expires =
                                    Math.min(
                                            Math.min(
                                                    num(mandate, "expiresAt"),
                                                    num(h.authorization.meta(), "expiresAt")),
                                            now + a.timeoutMs());
                    guard(now < expires, 410, "EXPIRED");
                    return sign(
                            h.store.keys(),
                            "call-ticket",
                            obj(
                                    "taskId",
                                    h.task,
                                    "attemptId",
                                    attempt,
                                    "authorizationId",
                                    auth,
                                    "authorizationVersion",
                                    h.version,
                                    "eventId",
                                    e.id(),
                                    "eventHash",
                                    e.hash(),
                                    "caller",
                                    signed.actor(),
                                    "callee",
                                    callee,
                                    "action",
                                    action,
                                    "requestDigest",
                                    digest,
                                    "originalDigest",
                                    str(mandate, "requestDigest"),
                                    "inScope",
                                    inScope,
                                    "fixture",
                                    str(mandate, "fixture"),
                                    "issuedAt",
                                    now,
                                    "expiresAt",
                                    expires,
                                    "upstream",
                                    refs,
                                    "retryOf",
                                    retry,
                                    "mandateId",
                                    id(mandate, "mandateId")));
                })
                .response();
    }

    byte[] acknowledge(Stored call) {
        var n = n();
        keys(n, "taskId attemptId ticketDigest resultDigest");
        guard(signed.actor().equals(call.agent()) && !h.action(call).kind().equals("execute"), 403, "IDENTITY");
        require(str(n, "resultDigest").matches("[a-f0-9]{64}"));
        return h.append(
                        "ACK",
                        signed.actor(),
                        call.action(),
                        call.id(),
                        call.attempt(),
                        message("call-ack", call.attempt()),
                        obj("resultDigest", str(n, "resultDigest")),
                        signed,
                        null)
                .response();
    }

    byte[] end() {
        var n = n();
        keys(n, "taskId mandateId authorizationId status reason");
        var p = h.run.reply();
        var id = id(n, "mandateId");
        guard(
                signed.actor().equals(str(p, "audience"))
                        && id.equals(id(p, "mandateId"))
                        && id(n, "authorizationId").equals(id(p, "authorizationId"))
                        && num(p, "expiresAt") > System.currentTimeMillis(),
                403,
                "MANDATE");
        require(str(n, "status").matches("COMPLETED|FAILED") && str(n, "reason").matches("[A-Z_0-9]{0,64}"));
        return h.append(
                        "END",
                        signed.actor(),
                        "END",
                        h.run.id(),
                        id,
                        message("run-end", id),
                        obj("status", str(n, "status"), "reason", str(n, "reason")),
                        signed,
                        null)
                .response();
    }
}
