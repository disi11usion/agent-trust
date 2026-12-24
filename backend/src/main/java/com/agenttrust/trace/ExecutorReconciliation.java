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
        for (var endpoint : client.endpoints) {
            var name = endpoint.agentId();
            var expected = new HashSet<String>();
            for (var s : h.all()) {
                if (s.type().equals("EXEC_RESULT") && name.equals(s.agent())) expected.add(sha256(s.raw()));
                if (s.body() != null
                        && s.body().hasNonNull("witness")
                        && name.equals(h.action(h.call(s)).witness()))
                    expected.add(sha256(decode(str(s.body(), "witness"))));
            }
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
                        var item = registry.open(key.equals("receipts") ? "tool-receipt" : "execution-receipt", raw);
                        require(name.equals(item.actor()) && h.task().equals(id(item.data(), "taskId")));
                        String digest = sha256(raw);
                        entries.add(obj(
                                kv("agentId", name),
                                kv("digest", digest),
                                kv("status", expected.remove(digest) ? "MATCH" : "EXTRA")));
                    }
                }
                for (var digest : expected)
                    entries.add(obj(kv("agentId", name), kv("digest", digest), kv("status", "MISSING")));
            } catch (Exception failure) {
                if (failure instanceof InterruptedException)
                    Thread.currentThread().interrupt();
                entries.add(obj(kv("agentId", name), kv("status", "UNAVAILABLE")));
            }
        }
        return obj(kv("entries", entries));
    }
}
