package com.agenttrust.trace;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.evidence.TraceTiming.measure;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.ledger.Evaluation;
import com.agenttrust.ledger.TaskHistory;
import com.agenttrust.ledger.VerdictReplay;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Builds one read-only report from a verified history. Create a new instance for each report. */
final class TraceReportBuilder {
    private final TaskHistory h;
    private final long now = System.currentTimeMillis();
    private final ReportFields fields;
    private final VerdictReplay replay;
    private final AuthorizationHistory history;
    private final List<JsonNode> declarations = new ArrayList<>(),
            events = new ArrayList<>(),
            edges = new ArrayList<>(),
            proposals = new ArrayList<>();

    TraceReportBuilder(TaskHistory h) {
        this.h = h;
        this.fields = new ReportFields(h);
        history = new AuthorizationHistory(h);
        replay = new VerdictReplay(h);
    }

    JsonNode report(UUID focus) {
        return report(focus, null, null);
    }

    JsonNode report(UUID focus, UUID fieldEvent, String field) {
        for (var s : h.all()) events.add(event(s));
        var graph = measure("fields", fields::graph);
        var versions = history.snapshot(now);
        var current = versions.isEmpty() ? null : versions.getLast();
        var pendingPlan = current == null && h.declaration() != null
                ? h.declaration().body().get("plan")
                : JSON.createArrayNode();
        var report = obj(
                kv("taskId", h.task()),
                kv("currentEventId", focus),
                kv("integrity", obj(kv("trusted", true), kv("historyHash", h.head()))),
                kv("originalRequest", str(h.root().meta(), "originalRequest")),
                kv("entryAgent", str(h.root().meta(), "entryAgent")),
                kv("declarations", declarations),
                kv(
                        "authorization",
                        h.authorization() == null ? null : h.authorization().meta()),
                kv("version", h.version()),
                kv("authorizationHistory", versions),
                kv("revoked", current != null && current.hasNonNull("revocationEventId")),
                kv("expired", current != null && current.get("expired").asBoolean()),
                kv("events", events),
                kv("fieldGraph", graph),
                kv("edges", edges),
                kv("proposals", proposals),
                kv("gaps", current == null ? List.of() : current.get("gaps")),
                kv("state", state()),
                kv("missingAgents", current == null ? pendingPlan : current.get("missingAgents")),
                kv("extraAgents", current == null ? List.of() : current.get("extraAgents")),
                kv("unused", current == null ? List.of() : current.get("unused")));
        if (focus != null) {
            var trace = measure("graph", () -> new BackwardTraceBuilder(h).build(focus, events));
            var context = history.context(focus);
            report.set("authorizationContext", context);
            report.set("completeness", new Completeness(h, trace, context, now).report());
            report.set(
                    "driftAnalysis",
                    JSON.valueToTree(measure(
                            "fields",
                            () -> new DriftAnalyzer(h, graph, events).analyze(trace, context, fieldEvent, field))));
            report.set("backwardTrace", JSON.valueToTree(trace));
        }
        return report;
    }

    private String state() {
        if (h.run() == null) return "PENDING";
        if (h.ended()) return "ENDED";
        return num(h.run().reply(), "expiresAt") <= now ? "INTERRUPTED" : "RUNNING";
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
                var declaration = obj(
                        kv("digest", digest),
                        kv("declaration", s.body()),
                        kv("expands", s.meta().get("expands")));
                history.declaration(s, declaration);
                declarations.add(declaration);
            }
            case "AUTHORIZE" -> row.set("authorization", s.meta());
            case "SUBGRANT" -> row.set("delegation", com.agenttrust.ledger.Delegation.summary(s));
            case "ACCEPT" -> call(row, s);
            case "VERDICT" -> {
                row.set("conclusion", JSON.valueToTree(h.bindings().conclusion(s.id())));
                row.set("decision", measure("replay", () -> replay.project(s)));
            }
            case "EXEC_RESULT" -> {
                row.set("executionBinding", JSON.valueToTree(h.bindings().receipt(s.id())));
                row.put("executedAt", num(s.body(), "executedAt"));
                row.put("afterRevocation", history.afterRevocation(s));
                row.put("receivedAfterRevocation", history.afterRevocation(s));
                row.put("reportedExecutionRelativeToRevocation", history.executionTiming(s));
                content(row, s);
            }
            case "RETURN", "FAILURE" -> content(row, s);
            case "EXEC_REQ" -> {
                row.set("latestVerdictEventId", JSON.valueToTree(h.bindings().latest(s.id())));
                var visible = content(row, s);
                if (s.version(h.version())) proposals.add(proposal(s, visible));
            }
        }
        history.record(s, row);
        return row;
    }

    private void edge(Object source, Stored target, String kind) {
        edges.add(obj(kv("source", source), kv("target", target.id()), kv("kind", kind)));
    }

    private void call(ObjectNode row, Stored s) {
        String callee = str(s.body(), "callee"), state = Evaluation.status(h, s, now);
        row.put("callee", callee);
        row.set("inputEvidence", com.agenttrust.ledger.InputEvidence.project(h, s));
        row.put("actionKind", h.action(s).kind());
        row.put("state", state);
        row.set("differences", JSON.valueToTree(fields.differences(s)));
        for (var key : List.of("drift", "undeclared", "provided"))
            row.set(key, s.meta().get(key));
        row.set("inScope", s.reply().get("inScope"));
        if (s.body().hasNonNull("retryOf")) edge(str(s.body(), "retryOf"), s, "RETRY_OF");
    }

    private ObjectNode content(ObjectNode row, Stored s) {
        var visible = measure("fields", () -> fields.project(row, s));
        var call = h.inspections().get(s.id()).call();
        row.set("used", s.meta().get("used"));
        row.set("selected", s.meta().get("selected"));
        boolean decision = h.action(call).kind().equals("decide");
        for (var ref : s.meta().get("used")) {
            edge(ref, s, decision ? "DECISION" : "DATA");
        }
        return visible;
    }

    private JsonNode proposal(Stored s, ObjectNode visible) {
        boolean executed = h.execution(s.id()) != null;
        var assessment = Evaluation.evaluate(h, s, null, now).outcome();
        var verdict = h.byId().get(h.bindings().latest(s.id()));
        boolean decided = verdict != null && h.find("CONFLICT", s.id()) == null;
        return obj(
                kv("id", s.id()),
                kv("requestHash", s.eventHash()),
                kv("action", s.action()),
                kv("content", visible),
                kv("executed", executed),
                kv(
                        "executionStatus",
                        h.find("CONFLICT", s.id()) != null ? "CONFLICT" : executed ? "RECEIPTED" : "UNKNOWN"),
                kv("currentAssessment", assessment),
                kv(
                        "latestSignedAssessment",
                        verdict == null ? null : verdict.event().output()),
                kv("latestVerdictEventId", verdict == null ? null : verdict.id()),
                // Preserve the legacy projection for existing protocol 60 consumers.

                kv("assessmentSource", decided ? "SIGNED_QUERY" : "CURRENT_EVALUATION"),
                kv("assessment", decided ? verdict.event().output() : assessment),
                kv("canConfirm", !executed && assessment.value().equals("NEEDS_APPROVAL")));
    }
}
