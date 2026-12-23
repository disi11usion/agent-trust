package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;

import com.agenttrust.contract.*;
import java.util.*;
import tools.jackson.databind.JsonNode;

record Views60(History60 h) {
    JsonNode report(UUID focus) {
        var declarations = new ArrayList<JsonNode>();
        var events = new ArrayList<JsonNode>();
        var proposals = new ArrayList<JsonNode>();
        var used = new HashSet<String>();
        var actual = new LinkedHashSet<String>();
        var results = new LinkedHashSet<String>();
        var gaps = new ArrayList<UUID>();
        var edges = new ArrayList<JsonNode>();
        for (var s : h.all) {
            var e = s.event();
            var meta = s.meta();
            var row = obj(
                    "id",
                    s.id(),
                    "eventNo",
                    e.eventNo(),
                    "eventType",
                    s.type(),
                    "action",
                    s.action(),
                    "agentId",
                    s.agent(),
                    "attemptId",
                    s.attempt(),
                    "authorizationVersion",
                    e.authorizationVersion(),
                    "eventHash",
                    s.eventHash(),
                    "parentEventId",
                    e.parentEventId(),
                    "sourceType",
                    e.sourceType(),
                    "output",
                    e.output(),
                    "at",
                    e.at());
            if (e.parentEventId() != null)
                edges.add(obj(
                        "source",
                        e.parentEventId(),
                        "target",
                        s.id(),
                        "kind",
                        s.type().equals("AUTHORIZE") ? "AUTHORIZATION" : "INVOCATION"));
            if (s.type().equals("DECLARE"))
                declarations.add(
                        obj("digest", sha256(s.raw()), "declaration", s.body(), "expands", meta.get("expands")));
            if (s.type().equals("AUTHORIZE")) row.set("authorization", meta);
            if (s.type().equals("EXEC_RESULT")) {
                row.put("executedAt", num(s.body(), "executedAt"));
                row.put(
                        "afterRevocation",
                        h.all.stream()
                                .anyMatch(x -> x.type().equals("REVOKE")
                                        && x.version(e.authorizationVersion())
                                        && x.event().eventNo() < e.eventNo()));
            }
            if (s.type().equals("REQUEST") || s.type().equals("ROOT"))
                row.put("originalRequest", str(meta, "originalRequest"));
            if (s.type().equals("ACCEPT")) {
                String callee = str(s.body(), "callee"), state = Evaluation.status(h, s);
                row.put("callee", callee);
                row.put("state", state);
                row.set("drift", meta.get("drift"));
                var differences = new ArrayList<JsonNode>();
                for (var input : s.body().get("inputs")) {
                    var source = h.byId.get(id(input, "event"));
                    var definition = h.action(h.find("ACCEPT", source.attempt()));
                    fields(input.get("fields")).forEach((key, value) -> {
                        var expected = source.content().get(key);
                        var field = definition.output().get(key);
                        boolean visible = field != null && !field.sensitive();
                        if (!value.equals(expected))
                            differences.add(obj(
                                    "caller",
                                    s.agent(),
                                    "field",
                                    key,
                                    "event",
                                    source.id(),
                                    "expected",
                                    visible ? expected : null,
                                    "actual",
                                    visible ? value : null));
                    });
                }
                row.set("differences", JSON.valueToTree(differences));
                row.set("undeclared", meta.get("undeclared"));
                row.set("provided", meta.get("provided"));
                row.set("inScope", s.reply().get("inScope"));
                if (s.version(h.version)) {
                    actual.add(callee);
                    if (!state.matches("MATCHED|EXECUTED|REVIEWED")) gaps.add(s.id());
                }
                if (s.body().hasNonNull("retryOf"))
                    edges.add(obj("source", str(s.body(), "retryOf"), "target", s.id(), "kind", "RETRY_OF"));
            }
            if (s.type().matches("EXEC_RESULT|RETURN|EXEC_REQ|FAILURE")) {
                var call = h.find("ACCEPT", s.attempt());
                var a = h.action(call);
                var content = s.content();
                if (s.type().equals("RETURN") && s.version(h.version)) results.add(s.id().toString());
                var lineage = new ArrayList<JsonNode>();
                var data = obj();
                for (var f : Results60.inspect(h, call, s.body(), content)) {
                    boolean hidden = a.output().get(f.field()).sensitive();
                    if (!hidden) data.put(f.field(), f.actual());
                    var refs = new TreeMap<String, String>();
                    for (var ref : f.sources().entrySet()) {
                        String k = ref.getKey();
                        String prefix = k.substring(0, k.indexOf('.'));
                        String attr = k.substring(k.indexOf('.') + 1);
                        boolean redact = hidden;
                        if (valid("uuid", prefix)) {
                            var src = h.byId.get(UUID.fromString(prefix));
                            var field = h.action(h.find("ACCEPT", src.attempt()))
                                    .output()
                                    .get(attr);
                            redact |= field == null || field.sensitive();
                        } else if (prefix.equals("self"))
                            redact |= a.output().get(attr).sensitive();
                        refs.put(k, redact ? "***" : ref.getValue());
                    }
                    lineage.add(obj(
                            "field",
                            f.field(),
                            "state",
                            f.state(),
                            "sensitive",
                            hidden,
                            "sources",
                            refs,
                            "actual",
                            hidden ? null : f.actual()));
                }
                if (content.containsKey("error")) data.put("error", content.get("error"));
                row.set("content", data);
                row.set("lineage", JSON.valueToTree(lineage));
                row.set("used", meta.get("used"));
                row.set("selected", meta.get("selected"));
                for (var ref : meta.get("used")) {
                    used.add(ref.asString());
                    edges.add(obj(
                            "source", ref, "target", s.id(), "kind", a.kind().equals("decide") ? "DECISION" : "DATA"));
                }
                if (s.type().equals("EXEC_REQ") && s.version(h.version)) {
                    var verdict = h.current().reversed().stream()
                            .filter(x -> x.type().equals("VERDICT")
                                    && x.event().parentEventId().equals(s.id()))
                            .findFirst();
                    var executed = h.current().stream()
                            .anyMatch(x -> x.type().equals("EXEC_RESULT")
                                    && id(x.body(), "requestId").equals(s.id()));
                    var assessment = Evaluation.assess(h, s, null, h.find("CONFLICT", s.id()) != null);
                    proposals.add(obj(
                            "id",
                            s.id(),
                            "requestHash",
                            s.eventHash(),
                            "action",
                            s.action(),
                            "content",
                            data,
                            "executed",
                            executed,
                            "assessment",
                            verdict.isPresent() && h.find("CONFLICT", s.id()) == null
                                    ? verdict.get().event().output()
                                    : assessment,
                            "canConfirm",
                            !executed && assessment.value().equals("NEEDS_APPROVAL")));
                }
            }
            events.add(row);
        }
        var plan = h.declaration == null
                ? List.<String>of()
                : strings(h.declaration.body().get("plan"), ".+");
        String state = h.run == null
                ? "PENDING"
                : h.ended()
                        ? "ENDED"
                        : num(h.run.reply(), "expiresAt") <= System.currentTimeMillis() ? "INTERRUPTED" : "RUNNING";
        return obj(
                "taskId",
                h.task,
                "currentEventId",
                focus,
                "integrity",
                obj("trusted", true, "historyHash", h.head()),
                "originalRequest",
                str(h.root().meta(), "originalRequest"),
                "entryAgent",
                str(h.root().meta(), "entryAgent"),
                "declarations",
                declarations,
                "authorization",
                h.authorization == null ? null : h.authorization.meta(),
                "version",
                h.version,
                "revoked",
                h.authorization != null && h.revoked(),
                "events",
                events,
                "edges",
                edges,
                "proposals",
                proposals,
                "gaps",
                gaps,
                "state",
                state,
                "missingAgents",
                Review.diff(plan, actual),
                "extraAgents",
                Review.diff(actual, plan),
                "unused",
                Review.diff(results, used));
    }
}
