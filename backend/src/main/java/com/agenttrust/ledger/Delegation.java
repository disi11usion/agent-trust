package com.agenttrust.ledger;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Registry.*;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.contract.Scope;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** A recipient can register only the listed callee/action pairs. The root mandate never travels down the chain. */
public record Delegation(Stored event, Scope scope, List<String> resources, Delegation parent) {
    private static final int DEPTH = 4;

    public static UUID runId(Stored credential) {
        return credential.type().equals("SUBGRANT") ? id(credential.reply(), "runEventId") : credential.id();
    }

    private static Stored parent(TaskHistory h, JsonNode n) {
        var key = id(n, "parentId");
        if (key.equals(id(h.run.reply(), "mandateId"))) return h.run;
        var p = h.find("SUBGRANT", key);
        guard(p != null && runId(p).equals(h.run.id()), 403, "PARENT");
        return p;
    }

    private static Delegation check(TaskHistory h, Stored s, String actor, JsonNode n, Stored p, long at) {
        keys(
                n,
                "taskId authorizationId authorizationVersion delegationId delegatee parentId parentDigest resources grant canRedelegate remainingDepth expiresAt");
        var prior = h.delegations.get(p.id());
        var child = str(n, "delegatee");
        var depth = num(n, "remainingDepth");
        var expires = num(n, "expiresAt");
        guard(
                !h.ended()
                        && h.inactiveReason(at) == null
                        && h.task.equals(id(n, "taskId"))
                        && id(n, "authorizationId").equals(h.authorization.attempt())
                        && num(n, "authorizationVersion") == h.version
                        && h.catalogs.get(h.version).containsKey(child)
                        && actor.equals(str(p.reply(), "audience"))
                        && sha256(p.response()).equals(str(n, "parentDigest"))
                        && !child.equals(str(h.run.reply(), "audience"))
                        && !id(n, "delegationId").equals(id(h.run.reply(), "mandateId"))
                        && (prior == null || p.body().get("canRedelegate").asBoolean())
                        && n.path("canRedelegate").isBoolean()
                        && (!n.get("canRedelegate").asBoolean() || depth > 0)
                        && depth >= 0
                        && depth < (prior == null ? DEPTH : num(p.body(), "remainingDepth"))
                        && at < expires
                        && expires <= num(p.reply(), "expiresAt")
                        && expires <= num(h.authorization.meta(), "expiresAt"),
                403,
                "DELEGATION");
        for (var a = prior; a != null; a = a.parent)
            guard(!child.equals(str(a.event.reply(), "audience")), 403, "CYCLE");
        var catalog =
                h.catalogs.get(h.version).values().stream().map(h.frozen::get).toList();
        var scope = Scope.read(n.get("grant"), catalog);
        var resources = strings(n.get("resources"), "[A-Za-z][A-Za-z0-9_-]{0,63}[.][A-Z][A-Z0-9_]{0,62}");
        guard(
                !scope.expands(prior == null ? h.scope : prior.scope)
                        && !resources.isEmpty()
                        && new HashSet<>(resources).size() == resources.size()
                        && (prior == null || prior.resources.containsAll(resources)),
                403,
                "EXPANSION");
        for (var ref : resources) {
            int dot = ref.indexOf('.');
            var contract = h.contract(h.version, ref.substring(0, dot));
            var a = contract == null ? null : contract.actions().get(ref.substring(dot + 1));
            guard(
                    a != null
                            && !a.kind().equals("declare")
                            && (!a.kind().matches("propose|execute")
                                    || scope.actions().contains(a.executes() == null ? a.name() : a.executes())),
                    403,
                    "RESOURCE");
        }
        return new Delegation(s, scope, resources, prior);
    }

    private static ObjectNode payload(TaskHistory h, UUID event, Stored p, String actor, JsonNode n, long at) {
        return obj(
                kv("eventId", event),
                kv("runEventId", h.run.id()),
                kv("parentEventId", p.id()),
                kv("authorizationEventId", h.authorization.id()),
                kv("delegator", actor),
                kv("audience", str(n, "delegatee")),
                kv("issuedAt", at),
                kv("expiresAt", num(n, "expiresAt")),
                kv("terms", n));
    }

    static byte[] issue(TaskHistory h, Signed signed, UUID key) {
        var n = signed.data();
        var p = parent(h, n);
        return h.append(
                        "SUBGRANT",
                        signed.actor(),
                        "DELEGATE",
                        p.id(),
                        key,
                        AgentCalls.message("delegation-request", key),
                        obj(),
                        signed,
                        e -> {
                            check(h, null, signed.actor(), n, p, e.at());
                            var raw = sign(
                                    h.store.keys(),
                                    "delegation-credential",
                                    payload(h, e.id(), p, signed.actor(), n, e.at()));
                            guard(raw.length <= 12000, 413, "CREDENTIAL_SIZE");
                            return raw;
                        })
                .response();
    }

    static Stored credential(TaskHistory h, String actor, JsonNode n, long at) {
        var raw = decode(str(n, "mandate"));
        if (Arrays.equals(raw, h.run.response())) {
            guard(actor.equals(str(h.run.reply(), "audience")) && !h.ended(), 403, "MANDATE");
            return h.run;
        }
        for (var d : h.delegations.values()) {
            var p = d.event;
            if (!Arrays.equals(raw, p.response())) continue;
            guard(
                    actor.equals(str(p.reply(), "audience"))
                            && !h.ended()
                            && h.inactiveReason(at) == null
                            && h.run.id().equals(runId(p))
                            && p.version(h.version)
                            && at < num(p.reply(), "expiresAt")
                            && d.resources.contains(str(n, "callee") + "." + str(n, "action")),
                    403,
                    "CREDENTIAL");
            return p;
        }
        throw new Denied(403, "MANDATE");
    }

    static void verify(TaskHistory h) {
        if (h.all.stream().noneMatch(s -> s.type().equals("SUBGRANT"))) return;
        var prefix = new TaskHistory(null, h.task, h.owner);
        for (var s : h.all) {
            if (s.type().equals("SUBGRANT") || s.type().equals("ACCEPT"))
                EvidenceJournal.validate("BINDING", s.event(), () -> {
                    var n = s.body();
                    long at = s.event().at();
                    require(s.version(prefix.version));
                    if (s.type().equals("ACCEPT")) {
                        var origin = credential(prefix, s.agent(), n, at);
                        require(prefix.byId
                                        .get(s.event().parentEventId())
                                        .event()
                                        .parentEventId()
                                        .equals(origin.id())
                                && num(s.reply(), "expiresAt") <= num(origin.reply(), "expiresAt"));
                    } else {
                        var p = parent(prefix, n);
                        require("delegation-request".equals(str(s.meta(), "kind"))
                                && s.attempt().equals(id(n, "delegationId"))
                                && s.attempt().equals(id(s.meta(), "messageKey"))
                                && p.id().equals(s.event().parentEventId())
                                && canonical(payload(prefix, s.id(), p, s.agent(), n, at))
                                        .equals(canonical(s.reply())));
                        var d = check(prefix, s, s.agent(), n, p, at);
                        h.delegations.put(s.id(), d);
                    }
                });
            prefix.advance(h, s);
        }
    }

    public static ObjectNode summary(Stored s) {
        var n = s.body();
        return obj(
                kv("delegationId", s.attempt()),
                kv("delegator", s.agent()),
                kv("delegatee", str(n, "delegatee")),
                kv("parentId", id(n, "parentId")),
                kv("parentEventId", s.event().parentEventId()),
                kv("authorizationEventId", id(s.reply(), "authorizationEventId")),
                kv("credentialDigest", sha256(s.response())),
                kv("issuedAt", s.event().at()),
                kv("expiresAt", num(n, "expiresAt")),
                kv("resources", n.get("resources")),
                kv("grant", n.get("grant")),
                kv("canRedelegate", n.get("canRedelegate")),
                kv("remainingDepth", num(n, "remainingDepth")));
    }
}
