package com.agenttrust.trace;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.ledger.TaskHistory;
import com.agenttrust.protocol.Registry;
import java.util.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
record ExecutorReconciliation(ExecutorClient client, Registry registry) {
    JsonNode compare(TaskHistory h) {
        var entries = new ArrayList<JsonNode>();
        var executors = new ArrayList<JsonNode>();
        var pending = new TreeMap<String, Map<String, Long>>();
        for (var s : h.all()) {
            if (s.type().equals("EXEC_RESULT"))
                pending.computeIfAbsent(s.agent(), _ -> new TreeMap<>())
                        .put(sha256(s.raw()), s.event().at());
            if (s.type().equals("ACCEPT") && h.action(s).kind().equals("execute"))
                pending.computeIfAbsent(str(s.body(), "callee"), _ -> new TreeMap<>());
            if (s.body() != null && s.body().hasNonNull("witness")) {
                var name = h.action(h.call(s)).witness();
                pending.computeIfAbsent(name, _ -> new TreeMap<>())
                        .put(sha256(decode(str(s.body(), "witness"))), s.event().at());
            }
        }
        boolean failed = false;
        for (var endpoint : client.endpoints) {
            var name = endpoint.agentId();
            var expected = pending.remove(name);
            if (expected == null) expected = new TreeMap<>();
            // Publish no partial matches when a later item from this executor fails verification.
            var checked = new ArrayList<JsonNode>();
            String status;
            try {
                var nonce = UUID.randomUUID();
                var signed = registry.open("executor-calls", client.get(endpoint, h.task(), nonce));
                var data = signed.data();
                require(name.equals(signed.actor())
                        && num(data, "version") == 1
                        && id(data, "taskId").equals(h.task())
                        && id(data, "nonce").equals(nonce));
                for (var key : List.of("receipts", "executions")) {
                    require(data.path(key).isArray());
                    for (var proof : data.get(key)) {
                        var raw = decode(proof.asString());
                        var kind = key.equals("receipts") ? "tool-receipt" : "execution-receipt";
                        var collected = expected.get(sha256(raw));
                        var item = collected == null
                                ? registry.open(kind, raw)
                                : registry.historical(kind, raw, collected);
                        require(name.equals(item.actor()) && h.task().equals(id(item.data(), "taskId")));
                        String digest = sha256(raw);
                        checked.add(obj(
                                kv("agentId", name),
                                kv("digest", digest),
                                kv("status", expected.remove(digest) != null ? "MATCH" : "EXTRA")));
                    }
                }
                for (var digest : expected.keySet())
                    checked.add(obj(kv("agentId", name), kv("digest", digest), kv("status", "MISSING")));
                entries.addAll(checked);
                status = checked.isEmpty() ? "EMPTY" : "COMPARED";
            } catch (Exception failure) {
                if (failure instanceof InterruptedException)
                    Thread.currentThread().interrupt();
                failed = true;
                status = failure instanceof java.io.IOException
                                || failure instanceof InterruptedException
                                || failure instanceof java.util.concurrent.ExecutionException
                                || failure instanceof java.util.concurrent.TimeoutException
                        ? "UNAVAILABLE"
                        : "FAILED";
            }
            executors.add(obj(kv("agentId", name), kv("status", status)));
        }
        for (var name : pending.keySet()) executors.add(obj(kv("agentId", name), kv("status", "NOT_CONFIGURED")));
        var status = client.endpoints.isEmpty()
                ? "NOT_CONFIGURED"
                : failed || !pending.isEmpty() ? "INCOMPLETE" : entries.isEmpty() ? "EMPTY" : "COMPARED";
        return obj(kv("status", status), kv("executors", executors), kv("entries", entries));
    }
}
