package com.agenttrust.trace;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.ledger.FieldProvenance;
import com.agenttrust.ledger.TaskHistory;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Redact values at the report boundary. Do not mutate the authenticated event or its output. */
final class ReportFields {
    private final TaskHistory h;
    private final FieldGraph.Index graph;
    private final FieldProvenance origins = new FieldProvenance();

    ReportFields(TaskHistory h) {
        this.h = h;
        graph = new FieldGraph.Index(h);
    }

    FieldGraph graph() {
        return graph.snapshot();
    }

    ObjectNode project(ObjectNode row, Stored result) {
        var inspection = Objects.requireNonNull(h.inspections().get(result.id()));
        var forwarded = origins.index(result, inspection);
        graph.add(result, inspection, origins, forwarded);
        var visible = obj();
        var lineage = new ArrayList<JsonNode>();
        var output = (ObjectNode) result.event().output().deepCopy();
        for (var f : inspection.findings()) {
            var field = inspection.action().output().get(f.field());
            var resolution = origins.get(result, f.field());
            boolean hidden = resolution.hidden();
            if (!hidden) visible.put(f.field(), f.actual());
            // A public alias must not disclose an explicitly sensitive source.
            else if (!field.sensitive()) output.remove(f.field());
            var sources = new TreeMap<>(f.sources());
            sources.replaceAll((ref, value) -> hidden || hiddenSource(result, ref) ? "***" : value);
            lineage.add(obj(
                    kv("field", f.field()),
                    kv("origin", field.origin().isEmpty() ? "undeclared" : field.origin()),
                    kv("state", f.state()),
                    kv("sensitive", hidden),
                    kv("sources", sources),
                    kv("actual", hidden ? null : f.actual()),
                    kv("provenance", resolution.provenance()),
                    kv("expectedProvenance", resolution.expectedProvenance()),
                    kv("transfer", resolution.transfer())));
        }
        if (result.content().containsKey("error"))
            visible.put("error", result.content().get("error"));
        row.set("output", output);
        row.set("content", visible);
        row.set("lineage", JSON.valueToTree(lineage));
        return visible;
    }

    private boolean hidden(Stored result, String key) {
        var resolved = origins.get(result, key);
        return resolved == null || resolved.hidden();
    }

    private boolean hiddenSource(Stored s, String ref) {
        String[] parts = ref.split("\\.", 2);
        if (parts[0].equals("input"))
            return graph.hiddenParameter(h.inspections().get(s.id()).call(), parts[1]);
        if (parts[0].equals("self")) return hidden(s, parts[1]);
        return valid("uuid", parts[0]) && hidden(h.byId().get(UUID.fromString(parts[0])), parts[1]);
    }

    /** Inputs that no longer equal the signed upstream result. */
    List<JsonNode> differences(Stored call) {
        var differences = new ArrayList<JsonNode>();
        for (var input : call.body().get("inputs")) {
            var source = h.byId().get(id(input, "event"));
            var content = source.content();
            fields(input.get("fields")).forEach((key, value) -> {
                var expected = content.get(key);
                if (value.equals(expected)) return;
                boolean hidden = hidden(source, key);
                differences.add(obj(
                        kv("caller", call.agent()),
                        kv("field", key),
                        kv("event", source.id()),
                        kv("expected", hidden ? null : expected),
                        kv("actual", hidden ? null : value)));
            });
        }
        return differences;
    }
}
