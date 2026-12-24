package com.agenttrust.trace;

import static com.agenttrust.protocol.Wire.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.contract.Contract.*;
import com.agenttrust.contract.Review;
import com.agenttrust.ledger.HistoryFixture;
import com.agenttrust.ledger.Inspection;
import com.agenttrust.ledger.TaskHistory;
import com.agenttrust.protocol.EvidenceEvent;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;
import tools.jackson.databind.JsonNode;

abstract class FieldFixture {
    final TaskHistory h = HistoryFixture.create();
    final ReportFields report = new ReportFields(h);
    final String secret = "hidden-note";

    static Field field(String origin, String... refs) {
        return new Field("text", origin, List.of(refs), true, false, false);
    }

    Stored event(String type, String name, JsonNode body) {
        var event = new EvidenceEvent(
                UUID.randomUUID(),
                h.task(),
                h.all().size() + 1,
                null,
                UUID.randomUUID(),
                1,
                "Reporter",
                type,
                name,
                "SIGNED",
                obj(),
                body.path("content"),
                1);
        var row = new Stored(event, "", "", null, null, body, null);
        HistoryFixture.add(h, row);
        return row;
    }

    Stored result(
            String name, Map<String, Field> output, Map<String, String> content, List<Stored> used, Stored selected) {
        var inputs = used.stream()
                .map(e -> obj(kv("event", e.id()), kv("fields", e.content())))
                .toList();
        var call = event("ACCEPT", name, obj(kv("inputs", inputs), kv("parameters", obj())));
        var action = new Action(name, "query", output, null, null, 1000, 0, null, null);
        String choice = selected == null ? null : selected.id().toString();
        var row = event("RETURN", name, obj(kv("content", content), kv("selected", choice)));
        var findings =
                Review.check(action, Map.of(), used.stream().map(Stored::source).toList(), choice, content, Map.of());
        HistoryFixture.inspect(h, row.id(), new Inspection(call, action, findings, null));
        return row;
    }

    Stored note(boolean hidden) {
        return result(
                "REPORT",
                Map.of("note", new Field("text", "generated", List.of(), false, hidden, true)),
                Map.of("note", hidden ? secret : "public"),
                List.of(),
                null);
    }

    JsonNode project(Stored row) {
        var out = obj();
        report.project(out, row);
        return out;
    }
}
