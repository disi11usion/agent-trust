package com.agenttrust.trace;

import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Wire.*;
import static com.agenttrust.trace.FieldFixture.field;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.agenttrust.contract.*;
import com.agenttrust.contract.Contract.*;
import com.agenttrust.ledger.*;
import com.agenttrust.protocol.EvidenceEvent;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import com.agenttrust.protocol.Registry;
import java.util.*;
import tools.jackson.databind.JsonNode;

abstract class TransferFixture {
    final Registry registry = mock(Registry.class);
    final Map<String, Action> actions = new HashMap<>();
    final TaskHistory h = HistoryFixture.scoped(registry, new Scope(List.of("ORDER"), obj(), List.of(), obj()));
    final ReportFields fields = new ReportFields(h);
    final List<JsonNode> rows = new ArrayList<>();
    final byte[] raw = {1, 2};
    int version;
    JsonNode ticket;
    Stored auth;

    TransferFixture() {
        when(registry.approved()).thenReturn(Map.of("frozen", new Contract("Worker", "adapter", actions)));
        authorize();
    }

    void authorize() {
        var grant = UUID.randomUUID();
        ticket = obj(kv("authorizationId", grant), kv("mandateId", UUID.randomUUID()));
        var kind = version == 0 ? "ROOT" : "REQUEST";
        var request = event(kind, kind, null, UUID.randomUUID(), obj(), obj());
        var declaration = event("DECLARE", "DECLARE", request.id(), UUID.randomUUID(), obj(), obj());
        HistoryFixture.catalog(h, ++version, Map.of("Worker", "frozen"));
        auth = event(
                "AUTHORIZE",
                "AUTHORIZE",
                declaration.id(),
                grant,
                obj(kv("expiresAt", Long.MAX_VALUE), kv("authorizationId", grant)),
                obj());
    }

    Stored event(String type, String name, UUID parent, UUID attempt, JsonNode meta, JsonNode body) {
        var e = new EvidenceEvent(
                UUID.randomUUID(),
                h.task(),
                rows.size() + 1,
                parent,
                attempt,
                version,
                "Worker",
                type,
                name,
                "SIGNED",
                meta,
                obj(),
                1);
        var s = new Stored(e, "", "", raw, null, body, ticket);
        HistoryFixture.add(h, s);
        rows.add(obj(kv("id", s.id())));
        return s;
    }

    Stored result(
            String name,
            Map<String, Field> output,
            Map<String, String> content,
            List<Stored> used,
            Map<Stored, Map<String, String>> sent,
            Stored selected) {
        var id = UUID.randomUUID();
        var start = event("DELEGATE", name, auth.id(), id, obj(), obj());
        var inputs = sent.entrySet().stream()
                .map(e -> obj(kv("event", e.getKey().id()), kv("fields", e.getValue())))
                .toList();
        var drift = new ArrayList<String>();
        sent.forEach((s, m) -> m.forEach((key, v) -> {
            if (!v.equals(s.content().get(key))) drift.add(s.id() + "." + key);
        }));
        var call = event(
                "ACCEPT",
                name,
                start.id(),
                id,
                obj(
                        kv("provided", sent.keySet().stream().map(Stored::id).toList()),
                        kv("drift", drift),
                        kv("undeclared", false)),
                obj(kv("inputs", inputs), kv("callee", "Worker"), kv("parameters", obj())));
        boolean proposal = name.equals("ORDER");
        var action = new Action(name, proposal ? "propose" : "query", output, null, null, 1000, 0, null, null);
        actions.put(name, action);
        String choice = selected == null ? null : selected.id().toString();
        var findings =
                Review.check(action, Map.of(), used.stream().map(Stored::source).toList(), choice, content, Map.of());
        var parent = proposal ? call : event("INGEST", name, call.id(), id, obj(), obj());
        var result = event(
                proposal ? "EXEC_REQ" : "RETURN",
                name,
                parent.id(),
                id,
                obj(kv("used", used.stream().map(Stored::id).toList()), kv("selected", choice)),
                obj(kv("content", content), kv("selected", choice)));
        HistoryFixture.inspect(h, result.id(), new Inspection(call, action, findings, null));
        fields.project((tools.jackson.databind.node.ObjectNode) rows.getLast(), result);
        event("ACK", name, call.id(), id, obj(), obj(kv("resultDigest", sha256(raw))));
        return result;
    }

    Stored quote() {
        return result(
                "QUOTE",
                Map.of("value", field("generated"), "extra", field("external")),
                Map.of("value", "2", "extra", "text"),
                List.of(),
                Map.of(),
                null);
    }

    Stored copy(String name, Stored source, String sent, String actual) {
        return result(
                name,
                Map.of("value", field("copied", source.action() + ".value")),
                Map.of("value", actual),
                List.of(source),
                Map.of(source, sent == null ? Map.of() : Map.of("value", sent)),
                null);
    }

    BackwardTrace check(Stored order, String reason, int gaps) {
        var evaluation = Evaluation.assess(h, order, null);
        assertThat(evaluation.reasonCode()).isEqualTo(reason);
        assertThat(evaluation.value())
                .isEqualTo(
                        reason.equals("VERIFIED")
                                ? "TRUSTED"
                                : reason.equals("INCOMPLETE") ? "INCOMPLETE" : "DEVIATION");
        var trace = new BackwardTraceBuilder(h).build(order.id(), rows);
        assertThat(trace.gaps().stream().filter(g -> g.reason().equals("MISSING_TRANSFER")))
                .hasSize(gaps);
        return trace;
    }
}
