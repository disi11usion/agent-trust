package com.agenttrust.ledger;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Registry.*;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Input visibility is independent of result ACKs and of declared use. Never project field commitments. */
public final class InputEvidence {
    private InputEvidence() {}

    private static InputPolicy policy(TaskHistory h, Stored call) {
        return h.contract(call.event().authorizationVersion(), str(call.body(), "callee"))
                .inputEvidence();
    }

    private static void validate(TaskHistory h, Stored call, String actor, JsonNode n, boolean runtime, long at) {
        keys(
                n,
                "taskId authorizationVersion attemptId messageId callEventId ticketDigest requestDigest observedAt coverage inputs contextDigest");
        var callee = str(call.body(), "callee");
        var version = call.event().authorizationVersion();
        guard(
                runtime
                        ? actor.equals(policy(h, call).observer())
                                && !actor.equals(callee)
                                && !actor.equals(call.agent())
                                && h.catalogs.get(version).containsKey(actor)
                        : actor.equals(callee),
                403,
                "IDENTITY");
        long observed = num(n, "observedAt");
        guard(
                h.task.equals(id(n, "taskId"))
                        && num(n, "authorizationVersion") == version
                        && call.id().equals(id(n, "callEventId"))
                        && call.attempt().equals(id(n, "attemptId"))
                        && sha256(call.response()).equals(str(n, "ticketDigest"))
                        && requestDigest(call.body()).equals(str(n, "requestDigest"))
                        && observed >= num(call.reply(), "issuedAt")
                        && observed <= at
                        && at < num(call.reply(), "expiresAt"),
                403,
                "BINDING");
        var coverage = word(n, "coverage", runtime ? "FULL|PARTIAL|OUT_OF_SCOPE|UNAVAILABLE" : "FULL|PARTIAL");
        var inputs = n.path("inputs");
        require(inputs.isArray() && inputs.size() <= 16 && digest(inputs).equals(str(n, "contextDigest")));
        require(inputs.isEmpty() || coverage.matches("FULL|PARTIAL"));
        var seen = new HashSet<UUID>();
        for (var item : inputs) {
            keys(item, "event fields");
            UUID source = id(item, "event");
            var provided = input(call, source);
            require(provided != null && seen.add(source));
            fields(item.get("fields"))
                    .forEach((key, hash) -> require(provided.has(key) && hash.matches("[0-9a-f]{64}")));
        }
    }

    static byte[] record(TaskHistory h, Stored call, Signed signed, String kind) {
        var runtime = kind.equals("context-observation");
        String type = runtime ? "OBSERVED" : "RECEIVED";
        guard(h.find(type, call.attempt()) == null, 409, "CONFLICT");
        var n = signed.data();
        validate(h, call, signed.actor(), n, runtime, System.currentTimeMillis());
        return h.append(
                        type,
                        signed.actor(),
                        call.action(),
                        call.id(),
                        call.attempt(),
                        AgentCalls.message(kind, id(n, "messageId")),
                        obj(),
                        signed,
                        e -> {
                            guard(e.at() < num(call.reply(), "expiresAt"), 410, "EXPIRED");
                            return JSON.writeValueAsBytes(obj());
                        })
                .response();
    }

    static void verify(TaskHistory h) {
        var seen = new HashSet<String>();
        for (var s : h.all)
            if (s.type().matches("RECEIVED|OBSERVED"))
                EvidenceJournal.validate("BINDING", s.event(), () -> {
                    var call = h.call(s);
                    var runtime = s.type().equals("OBSERVED");
                    require(seen.add(s.type() + s.attempt())
                            && call.id().equals(s.event().parentEventId())
                            && call.event().eventNo() < s.event().eventNo()
                            && s.version(call.event().authorizationVersion())
                            && id(s.meta(), "messageKey").equals(id(s.body(), "messageId"))
                            && str(s.meta(), "kind").equals(runtime ? "context-observation" : "input-receipt"));
                    validate(h, call, s.agent(), s.body(), runtime, s.event().at());
                });
    }

    private static JsonNode input(Stored s, UUID source) {
        if (s != null)
            for (var row : s.body().get("inputs")) if (id(row, "event").equals(source)) return row.get("fields");
        return null;
    }

    private static String coverage(Stored s, String missing) {
        return s == null ? missing : str(s.body(), "coverage");
    }

    private static String state(Stored proof, UUID source, JsonNode sent, String name) {
        var actual = input(proof, source);
        if (actual == null || name != null && !actual.has(name))
            return "FULL".equals(coverage(proof, "")) ? "EXCLUDED" : "UNKNOWN";
        return name == null || hash(str(sent, name)).equals(str(actual, name)) ? "MATCH" : "CONFLICT";
    }

    public static boolean missing(TaskHistory h, Stored call) {
        var blocks = new HashSet<UUID>();
        checkRequired(h, call, new HashSet<>(), blocks);
        return !blocks.isEmpty();
    }

    static void checkRequired(TaskHistory h, Stored call, Set<UUID> refs, Set<UUID> blocks) {
        var rule = policy(h, call);
        if (rule.requireReceived()) requireProof(h, call, "RECEIVED", refs, blocks);
        if (rule.requireObserved()) requireProof(h, call, "OBSERVED", refs, blocks);
    }

    private static void requireProof(TaskHistory h, Stored call, String kind, Set<UUID> refs, Set<UUID> blocks) {
        var proof = h.find(kind, call.attempt());
        refs.add(call.id());
        if (proof != null) refs.add(proof.id());
        if (!"FULL".equals(coverage(proof, ""))) blocks.add(call.id());
        for (var item : call.body().get("inputs")) {
            var source = id(item, "event");
            var fields = item.get("fields");
            if (input(proof, source) == null
                    || fields.propertyNames().stream()
                            .anyMatch(k -> !state(proof, source, fields, k).equals("MATCH"))) blocks.add(call.id());
        }
        if (proof != null && blocks.contains(call.id())) blocks.add(proof.id());
    }

    private static ObjectNode evidence(Stored proof, String missing) {
        return obj(
                kv("coverage", coverage(proof, missing)),
                kv("eventId", proof == null ? null : proof.id()),
                kv("signer", proof == null ? null : proof.agent()),
                kv("observedAt", proof == null ? null : num(proof.body(), "observedAt")));
    }

    public static ObjectNode project(TaskHistory h, Stored call) {
        var receipt = h.find("RECEIVED", call.attempt());
        var context = h.find("OBSERVED", call.attempt());
        var result = h.result(call.attempt());
        var rows = new ArrayList<ObjectNode>();
        var policy = policy(h, call);
        for (var sent : call.body().get("inputs")) {
            var source = id(sent, "event");
            var fields = sent.get("fields");
            boolean used = result != null
                    && result.meta()
                            .get("used")
                            .valueStream()
                            .anyMatch(i -> i.asString().equals(source.toString()));
            String received = state(receipt, source, fields, null), observed = state(context, source, fields, null);
            var facts = new ArrayList<ObjectNode>();
            boolean conflict = received.equals("EXCLUDED") || used && observed.equals("EXCLUDED");
            boolean complete = received.equals("MATCH") && observed.equals("MATCH");
            for (var key : new TreeSet<>(fields.propertyNames())) {
                var r = state(receipt, source, fields, key);
                var o = state(context, source, fields, key);
                conflict |= r.matches("CONFLICT|EXCLUDED")
                        || o.equals("CONFLICT")
                        || o.equals("EXCLUDED")
                                && used
                                && h.inspections.get(result.id()).findings().stream()
                                        .anyMatch(f -> f.sources().containsKey(source + "." + key));
                complete &= r.equals("MATCH") && o.equals("MATCH");
                facts.add(obj(kv("field", key), kv("received", r), kv("observed", o)));
            }
            rows.add(obj(
                    kv("sourceEventId", source),
                    kv("provided", true),
                    kv("received", received),
                    kv("observed", observed),
                    kv("declaredUsed", result == null || result.type().equals("EXEC_RESULT") ? null : used),
                    kv(
                            "selected",
                            result == null || result.type().equals("EXEC_RESULT")
                                    ? null
                                    : source.toString().equals(maybe(result.meta(), "selected"))),
                    kv(
                            "visibility",
                            conflict
                                    ? "CONFLICTING"
                                    : complete
                                            ? "CORROBORATED"
                                            : observed.equals("MATCH")
                                                    ? "INDEPENDENTLY_OBSERVED"
                                                    : received.equals("MATCH")
                                                            ? "COUNTERPART_CONFIRMED"
                                                            : "SELF_DECLARED"),
                    kv("fields", facts)));
        }
        return obj(
                kv("policy", policy),
                kv("receipt", evidence(receipt, "UNKNOWN")),
                kv("context", evidence(context, policy.observer() == null ? "NOT_DEPLOYED" : "UNREPORTED")),
                kv("resultEventId", result == null ? null : result.id()),
                kv("inputs", rows));
    }
}
