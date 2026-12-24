package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.agenttrust.contract.*;
import com.agenttrust.remote.EvidenceEvent.Stored;
import java.security.*;
import java.util.*;
import java.util.function.*;
import tools.jackson.databind.JsonNode;

record CallResults(TaskHistory h, Stored call, Signed signed) {
    /** Keep the verified witness identity with the findings, never a new copy of its envelope. */
    record Inspection(Stored call, Contract.Action action, List<Review.Finding> findings, String witnessAgent) {}

    private static Inspection inspect(TaskHistory h, Stored call, JsonNode body, Map<String, String> content) {
        var action = h.action(call);
        boolean execution = action.kind().equals("execute");
        var used = execution
                ? List.of(id(body, "requestId"))
                : strings(body.path("used"), "[0-9a-f-]{36}").stream()
                        .map(UUID::fromString)
                        .toList();
        require(used.size() == new HashSet<>(used).size());
        if (content.containsKey("error")) require(!body.hasNonNull("selected"));
        var sources = used.stream()
                .map(k -> {
                    guard(
                            call.meta()
                                    .get("provided")
                                    .valueStream()
                                    .anyMatch(x -> x.asString().equals(k.toString())),
                            400,
                            "REFERENCE");
                    var parent = h.byId.get(k);
                    require(parent != null
                            && parent.version(call.event().authorizationVersion())
                            && parent.event().eventNo() < call.event().eventNo()
                            && parent.type().matches("RETURN|FAILURE|EXEC_RESULT|EXEC_REQ"));
                    return parent.source();
                })
                .toList();
        var witness = new TreeMap<String, String>();
        String witnessAgent = null;
        if (action.witness() != null) {
            if (!body.path("witness").isNull() && body.has("witness")) {
                var proof = h.store.registry().open("tool-receipt", decode(str(body, "witness")));
                var w = proof.data();
                require(action.witness().equals(proof.actor())
                        && h.catalogs.get(call.event().authorizationVersion()).containsKey(proof.actor())
                        && h.task.equals(id(w, "taskId"))
                        && call.attempt().equals(id(w, "attemptId"))
                        && str(w, "ticketDigest").equals(sha256(call.response()))
                        && str(w, "requestDigest").equals(requestDigest(call.body()))
                        && str(w, "status").equals(content.getOrDefault("error", "OK")));
                witnessAgent = proof.actor();
                witness.putAll(fields(w.path("content")));
            } else require("RESULT_UNKNOWN".equals(content.get("error")));
        } else require(!body.hasNonNull("witness"));
        var findings = Review.check(
                action, fields(call.body().get("parameters")), sources, maybe(body, "selected"), content, witness);
        return new Inspection(call, action, List.copyOf(findings), witnessAgent);
    }

    static Inspection verify(TaskHistory h, Stored s) {
        var call = h.find("ACCEPT", s.attempt());
        require(s.version(call.event().authorizationVersion())
                && s.agent().equals(str(call.body(), "callee"))
                && sha256(call.response()).equals(str(s.body(), "ticketDigest")));
        var content = s.content();
        require(digest(JSON.valueToTree(content)).equals(str(s.meta(), "contentDigest")));
        var inspected = inspect(h, call, s.body(), content);
        var sensitive = new TreeSet<String>();
        for (String k : content.keySet())
            if (!k.equals("error") && h.action(call).output().get(k).sensitive()) sensitive.add(k);
        require(sensitive.equals(h.salts.getOrDefault(s.id(), Map.of()).keySet()));
        for (var salt : h.salts.getOrDefault(s.id(), Map.of()).entrySet())
            require(str(s.event().output(), salt.getKey()).equals(mask(salt.getValue(), content.get(salt.getKey()))));
        return inspected;
    }

    static String mask(byte[] salt, String value) {
        byte[] bytes = value.getBytes(UTF_8);
        byte[] buffer = Arrays.copyOf(salt, salt.length + bytes.length);
        System.arraycopy(bytes, 0, buffer, salt.length, bytes.length);
        return sha256(buffer);
    }

    Stored recordResult(boolean execution, Function<EvidenceEvent, byte[]> answer) {
        var n = signed.data();
        var a = h.action(call);
        guard(
                execution == a.kind().equals("execute") && signed.actor().equals(str(call.body(), "callee")),
                403,
                "IDENTITY");
        if (!execution) {
            keys(n, "taskId attemptId ticketDigest used selected content completedAt witness");
            long completed = num(n, "completedAt");
            require(completed >= num(call.reply(), "issuedAt")
                    && completed <= System.currentTimeMillis()
                    && completed < num(call.reply(), "expiresAt"));
        }
        var content = fields(n.path(execution ? "parameters" : "content"));
        if (execution) content.put("executionId", str(n, "executionId"));
        var findings = inspect(h, call, n, content).findings();
        String type = execution
                ? "EXEC_RESULT"
                : content.containsKey("error") ? "FAILURE" : a.kind().equals("propose") ? "EXEC_REQ" : "RETURN";
        var meta = AgentCalls.message(execution ? "execution-receipt" : "agent-result", call.attempt());
        meta.put("contentDigest", digest(JSON.valueToTree(content)));
        meta.set("used", execution ? JSON.valueToTree(List.of(id(n, "requestId"))) : n.get("used"));
        if (n.hasNonNull("selected")) meta.put("selected", str(n, "selected"));
        var out = obj();
        var salts = new TreeMap<String, byte[]>();
        if (content.containsKey("error")) out.put("error", content.get("error"));
        var declaration = h.byId.get(h.all.stream()
                .filter(s ->
                        s.type().equals("AUTHORIZE") && s.version(call.event().authorizationVersion()))
                .findFirst()
                .orElseThrow()
                .event()
                .parentEventId());
        var refs = strings(declaration.body().get("keyFields"), ".+");
        for (var f : findings) {
            String k = f.field(), v = f.actual();
            String ref = a.name() + "." + k;
            if (f.state().equals("EXTERNAL_UNTRUSTED")) meta.put("source", f.state());
            if (a.output().get(k).sensitive()) {
                var salt = new SecureRandom().generateSeed(32);
                salts.put(k, salt);
                out.put(k, mask(salt, v));
            } else if (execution
                    || type.equals("EXEC_REQ")
                    || refs.contains(ref)
                    || declaration.body().get("requestedGrant").get("limits").has(ref))
                out.put(k, v.length() > 256 ? hash(v) : v);
        }
        var parent = call.id();
        if (type.equals("RETURN"))
            parent = h.append(
                            a.kind().equals("query") ? "INGEST" : "DECISION",
                            signed.actor(),
                            a.name(),
                            parent,
                            call.attempt(),
                            obj(
                                    kv("contentDigest", str(meta, "contentDigest")),
                                    kv("source", meta.path("source").asString("SIGNED"))),
                            obj(),
                            null,
                            null)
                    .id();
        var s = h.append(type, signed.actor(), a.name(), parent, call.attempt(), meta, out, signed, answer);
        salts.forEach((k, v) -> h.store
                .db()
                .sql("insert into evidence_salts values(:t,:e,:k,:v)")
                .param("t", h.task)
                .param("e", s.id())
                .param("k", k)
                .param("v", v)
                .update());
        return s;
    }

    byte[] result() {
        return recordResult(
                        false,
                        e -> sign(
                                h.store.keys(),
                                "result-receipt",
                                obj(
                                        kv("taskId", h.task),
                                        kv("attemptId", call.attempt()),
                                        kv("ticketDigest", sha256(call.response())),
                                        kv("eventId", e.id()),
                                        kv("eventHash", e.hash()),
                                        kv("resultDigest", sha256(signed.raw())))))
                .response();
    }
}
