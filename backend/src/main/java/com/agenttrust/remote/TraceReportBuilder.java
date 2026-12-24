package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Wire.*;

import com.agenttrust.contract.*;
import com.agenttrust.remote.EvidenceEvent.Stored;
import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Builds one read-only report from a verified history. Create a new instance for each report. */
final class TraceReportBuilder {
    private final TaskHistory h;
    private final List<JsonNode> declarations = new ArrayList<>(),
            events = new ArrayList<>(),
            edges = new ArrayList<>(),
            proposals = new ArrayList<>();
    private final Set<String> called = new LinkedHashSet<>(), results = new LinkedHashSet<>(), used = new HashSet<>();
    private final List<UUID> gaps = new ArrayList<>();

    TraceReportBuilder(TaskHistory h) {
        this.h = h;
    }

    JsonNode report(UUID focus) {
        for (var s : h.all) events.add(event(s));
        var plan = h.declaration == null
                ? List.<String>of()
                : strings(h.declaration.body().get("plan"), ".+");
        var report = obj(
                kv("taskId", h.task),
                kv("currentEventId", focus),
                kv("integrity", obj(kv("trusted", true), kv("historyHash", h.head()))),
                kv("originalRequest", str(h.root().meta(), "originalRequest")),
                kv("entryAgent", str(h.root().meta(), "entryAgent")),
                kv("declarations", declarations),
                kv("authorization", h.authorization == null ? null : h.authorization.meta()),
                kv("version", h.version),
                kv("revoked", h.authorization != null && h.revoked()),
                kv("events", events),
                kv("edges", edges),
                kv("proposals", proposals),
                kv("gaps", gaps),
                kv("state", state()),
                kv("missingAgents", Review.diff(plan, called)),
                kv("extraAgents", Review.diff(called, plan)),
                kv("unused", Review.diff(results, used)));
        if (focus != null) {
            var trace = new BackwardTraceBuilder(h).build(focus, events);
            report.set("backwardTrace", JSON.valueToTree(trace));
        }
        return report;
    }

    private String state() {
        if (h.run == null) return "PENDING";
        if (h.ended()) return "ENDED";
        return num(h.run.reply(), "expiresAt") <= System.currentTimeMillis() ? "INTERRUPTED" : "RUNNING";
    }

    private ObjectNode event(Stored s) {
        var e = s.event();
        var row = obj(
                kv("id", s.id()),
                kv("eventNo", e.eventNo()),
                kv("eventType", s.type()),
                kv("action", s.action()),
                kv("agentId", s.agent()),
                kv("messageSigner", s.raw() == null ? null : s.agent()),
                kv("attemptId", s.attempt()),
                kv("authorizationVersion", e.authorizationVersion()),
                kv("eventHash", s.eventHash()),
                kv("parentEventId", e.parentEventId()),
                kv("sourceType", e.sourceType()),
                kv("output", e.output()),
                kv("at", e.at()));
        if (e.parentEventId() != null)
            edge(e.parentEventId(), s, s.type().equals("AUTHORIZE") ? "AUTHORIZATION" : "INVOCATION");
        switch (s.type()) {
            case "ROOT", "REQUEST" -> row.put("originalRequest", str(s.meta(), "originalRequest"));
            case "DECLARE" -> {
                var digest = sha256(s.raw());
                row.put("declarationDigest", digest);
                declarations.add(obj(
                        kv("digest", digest),
                        kv("declaration", s.body()),
                        kv("expands", s.meta().get("expands"))));
            }
            case "AUTHORIZE" -> row.set("authorization", s.meta());
            case "ACCEPT" -> call(row, s);
            case "VERDICT" -> row.set("conclusion", JSON.valueToTree(h.bindings.conclusion(s.id())));
            case "EXEC_RESULT" -> {
                row.set("executionBinding", JSON.valueToTree(h.bindings.receipt(s.id())));
                row.put("executedAt", num(s.body(), "executedAt"));
                row.put("afterRevocation", afterRevocation(s));
                content(row, s);
            }
            case "RETURN", "FAILURE" -> {
                if (s.type().equals("RETURN") && s.version(h.version)) results.add(s.id().toString());
                content(row, s);
            }
            case "EXEC_REQ" -> {
                row.set("latestVerdictEventId", JSON.valueToTree(h.bindings.latest(s.id())));
                var visible = content(row, s);
                if (s.version(h.version)) proposals.add(proposal(s, visible));
            }
        }
        return row;
    }

    private void edge(Object source, Stored target, String kind) {
        edges.add(obj(kv("source", source), kv("target", target.id()), kv("kind", kind)));
    }

    private boolean afterRevocation(Stored s) {
        return h.all.stream()
                .anyMatch(x -> x.type().equals("REVOKE")
                        && x.version(s.event().authorizationVersion())
                        && x.event().eventNo() < s.event().eventNo());
    }

    private void call(ObjectNode row, Stored s) {
        String callee = str(s.body(), "callee"), state = Evaluation.status(h, s);
        row.put("callee", callee);
        row.put("actionKind", h.action(s).kind());
        row.put("state", state);
        row.set("differences", JSON.valueToTree(differences(s)));
        for (var key : List.of("drift", "undeclared", "provided"))
            row.set(key, s.meta().get(key));
        row.set("inScope", s.reply().get("inScope"));
        if (s.version(h.version)) {
            called.add(callee);
            if (Evaluation.unresolved(state)) gaps.add(s.id());
        }
        if (s.body().hasNonNull("retryOf")) edge(str(s.body(), "retryOf"), s, "RETRY_OF");
    }

    /** Inputs that no longer equal the signed upstream result. */
    private List<JsonNode> differences(Stored call) {
        var differences = new ArrayList<JsonNode>();
        for (var input : call.body().get("inputs")) {
            var source = h.byId.get(id(input, "event"));
            fields(input.get("fields")).forEach((key, value) -> {
                var expected = source.content().get(key);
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

    private boolean hidden(Stored result, String key) {
        var field = h.action(h.call(result)).output().get(key);
        return field == null || field.sensitive();
    }

    private ObjectNode content(ObjectNode row, Stored s) {
        var call = h.call(s);
        var content = s.content();
        var visible = obj();
        var lineage = new ArrayList<JsonNode>();
        for (var f : CallResults.inspect(h, call, s.body(), content)) {
            boolean hidden = hidden(s, f.field());
            if (!hidden) visible.put(f.field(), f.actual());
            var sources = new TreeMap<>(f.sources());
            sources.replaceAll((ref, value) -> hidden || hiddenSource(s, ref) ? "***" : value);
            lineage.add(obj(
                    kv("field", f.field()),
                    kv("state", f.state()),
                    kv("sensitive", hidden),
                    kv("sources", sources),
                    kv("actual", hidden ? null : f.actual())));
        }
        if (content.containsKey("error")) visible.put("error", content.get("error"));
        row.set("content", visible);
        row.set("lineage", JSON.valueToTree(lineage));
        row.set("used", s.meta().get("used"));
        row.set("selected", s.meta().get("selected"));
        boolean decision = h.action(call).kind().equals("decide");
        for (var ref : s.meta().get("used")) {
            used.add(ref.asString());
            edge(ref, s, decision ? "DECISION" : "DATA");
        }
        return visible;
    }

    private boolean hiddenSource(Stored s, String ref) {
        String[] parts = ref.split("\\.", 2);
        if (parts[0].equals("self")) return hidden(s, parts[1]);
        return valid("uuid", parts[0]) && hidden(h.byId.get(UUID.fromString(parts[0])), parts[1]);
    }

    private JsonNode proposal(Stored s, ObjectNode visible) {
        boolean executed = h.execution(s.id()) != null;
        var assessment = Evaluation.assess(h, s, null);
        var verdict = h.byId.get(h.bindings.latest(s.id()));
        boolean decided = verdict != null && h.find("CONFLICT", s.id()) == null;
        return obj(
                kv("id", s.id()),
                kv("requestHash", s.eventHash()),
                kv("action", s.action()),
                kv("content", visible),
                kv("executed", executed),
                kv("assessment", decided ? verdict.event().output() : assessment),
                kv("canConfirm", !executed && assessment.value().equals("NEEDS_APPROVAL")));
    }
}
