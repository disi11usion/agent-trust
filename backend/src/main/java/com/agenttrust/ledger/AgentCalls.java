package com.agenttrust.ledger;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.protocol.Registry.*;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;
import tools.jackson.databind.node.ObjectNode;

record AgentCalls(MandateService mandates, TaskHistory h, Signed signed) {
    static ObjectNode message(String kind, UUID key) {
        return obj(kv("kind", kind), kv("messageKey", key));
    }

    private void active(String actor, Map<String, byte[]> bodies) {
        var digest = h.catalogs.get(h.version).get(actor);
        guard(digest != null && bodies.containsKey(actor), 403, "UNKNOWN_AGENT");
        guard(h.store.registry().approved().containsKey(digest), 403, "CONTRACT_CHANGED");
        var a = mandates.manifests().decode(bodies.get(actor));
        guard(a.expiresAt() > System.currentTimeMillis(), 403, "MANIFEST_EXPIRED");
        guard(digest.equals(a.digest()) && actor.equals(a.agentId()), 403, "CONTRACT_CHANGED");
    }

    byte[] delegate(UUID key) {
        var child = str(signed.data(), "delegatee");
        var actors = new LinkedHashSet<>(List.of(child, signed.actor()));
        var bodies = mandates.manifests().participants(actors);
        for (var actor : actors) active(actor, bodies);
        return Delegation.issue(h, signed, key);
    }

    byte[] register(UUID attempt) {
        var n = signed.data();
        keys(n, "taskId attemptId mandate callee action parameters inputs retryOf");
        var mandate = h.run.reply();
        var credential = Delegation.credential(h, signed.actor(), n, System.currentTimeMillis());
        String callee = str(n, "callee"), action = str(n, "action");
        var contract = h.catalogs.get(h.version).containsKey(callee) ? h.contract(h.version, callee) : null;
        var a = contract == null ? null : contract.actions().get(action);
        var actors = new LinkedHashSet<>(List.of(callee, signed.actor()));
        if (a != null && a.witness() != null) actors.add(a.witness());
        var bodies = mandates.manifests().participants(actors);
        active(callee, bodies);
        active(signed.actor(), bodies);
        guard(a != null && !a.kind().equals("declare"), 403, "UNKNOWN_ACTION");
        if (a.witness() != null) active(a.witness(), bodies);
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
        if (retry != null) new CallRetryPolicy(h, n).check(a, digest);
        var auth = id(mandate, "authorizationId");
        var start = h.append(
                retry == null ? "DELEGATE" : "RETRY",
                signed.actor(),
                action,
                credential.id(),
                attempt,
                obj(kv("callee", callee), kv("retryOf", retry)),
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
                                                    num(credential.reply(), "expiresAt"),
                                                    num(h.authorization.meta(), "expiresAt")),
                                            now + a.timeoutMs());
                    guard(now < expires, 410, "EXPIRED");
                    return sign(
                            h.store.keys(),
                            "call-ticket",
                            obj(
                                    kv("taskId", h.task),
                                    kv("attemptId", attempt),
                                    kv("authorizationId", auth),
                                    kv("authorizationVersion", h.version),
                                    kv("eventId", e.id()),
                                    kv("eventHash", e.hash()),
                                    kv("caller", signed.actor()),
                                    kv("callee", callee),
                                    kv("action", action),
                                    kv("requestDigest", digest),
                                    kv("originalDigest", str(mandate, "requestDigest")),
                                    kv("inScope", inScope),
                                    kv("fixture", str(mandate, "fixture")),
                                    kv("issuedAt", now),
                                    kv("expiresAt", expires),
                                    kv("upstream", refs),
                                    kv("retryOf", retry),
                                    kv("mandateId", id(mandate, "mandateId"))));
                })
                .response();
    }

    byte[] acknowledge(Stored call) {
        var n = signed.data();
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
                        obj(kv("resultDigest", str(n, "resultDigest"))),
                        signed,
                        null)
                .response();
    }

    byte[] end() {
        var n = signed.data();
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
                        obj(kv("status", str(n, "status")), kv("reason", str(n, "reason"))),
                        signed,
                        null)
                .response();
    }
}
