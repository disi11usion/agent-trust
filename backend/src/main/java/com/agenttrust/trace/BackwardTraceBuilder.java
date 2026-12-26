package com.agenttrust.trace;

import static com.agenttrust.evidence.TraceTiming.measure;
import static com.agenttrust.protocol.Registry.*;
import static com.agenttrust.protocol.Wire.*;
import static com.agenttrust.trace.BackwardTrace.*;
import static com.agenttrust.trace.BackwardTrace.Kind.*;

import com.agenttrust.ledger.Evaluation;
import com.agenttrust.ledger.RequiredTransfers;
import com.agenttrust.ledger.TaskHistory;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;
import tools.jackson.databind.JsonNode;

/** One verified history only. Never look up a current mandate, agent or database row here. */
final class BackwardTraceBuilder {
    private final TaskHistory h;
    private final Map<UUID, Stored> calls = new HashMap<>(), results = new HashMap<>();
    private final Map<UUID, Stored> grants = new HashMap<>();
    private final Set<Relation> edges = new LinkedHashSet<>();
    private final Map<UUID, UUID> silentRetries = new HashMap<>();

    BackwardTraceBuilder(TaskHistory h) {
        this.h = h;
        for (var s : h.all()) {
            switch (s.type()) {
                case "AUTHORIZE" -> grants.put(id(s.meta(), "authorizationId"), s);
                case "ACCEPT" -> calls.put(s.attempt(), s);
                case "RETURN", "FAILURE", "EXEC_REQ", "EXEC_RESULT" -> results.put(s.attempt(), s);
            }
        }
    }

    BackwardTrace build(UUID focus, List<JsonNode> rows) {
        var target = h.byId().get(focus);
        guard(target != null, 404, "EVENT");
        for (var s : h.all()) connect(s);
        var path = measure("bfs", () -> upstream(focus, edges));
        var support = new HashSet<UUID>();
        // Siblings of a result can corroborate an attempt, but cannot supply its inputs.
        for (var s : h.all()) {
            var call = calls.get(s.attempt());
            if (call != null
                    && path.contains(call.id())
                    && s.type()
                            .matches(
                                    "ACK|VERDICT|RETURN|FAILURE|EXEC_REQ|EXEC_RESULT|INGEST|DECISION|RECEIVED|OBSERVED"))
                support.add(s.id());
            if (s.type().equals("CONFLICT") && path.contains(s.event().parentEventId())) support.add(s.id());
        }
        var ancestors = new ArrayList<UUID>();
        var supporting = new ArrayList<UUID>();
        var side = new ArrayList<UUID>();
        var gaps = new ArrayList<Gap>();
        for (var row : rows) {
            var key = id(row, "id");
            if (path.contains(key)) {
                if (!focus.equals(key)) ancestors.add(key);
                if (row.has("state")) {
                    if (com.agenttrust.ledger.InputEvidence.missing(h, h.byId().get(key)))
                        gaps.add(new Gap(key, "INPUT_PROOF"));
                    var state = str(row, "state");
                    if (Evaluation.unresolved(state)
                            && !(state.equals("UNKNOWN") && path.contains(silentRetries.get(key))))
                        gaps.add(new Gap(key, state));
                }
                if (row.path("lineage")
                        .valueStream()
                        .anyMatch(f -> str(f, "state").equals("MISSING"))) gaps.add(new Gap(key, "MISSING"));
            } else if (support.contains(key)) supporting.add(key);
            else side.add(key);
        }
        // A verdict or execution registration has no output fields of its own.
        var roots = new LinkedHashSet<UUID>();
        if (h.inspections().containsKey(focus)) roots.add(focus);
        else
            for (var edge : edges) {
                if (edge.target().equals(focus) && path.contains(edge.source())) roots.add(edge.source());
            }
        for (var root : roots) {
            for (var gap : RequiredTransfers.missing(h, root)) {
                gaps.add(new Gap(
                        gap.eventId(),
                        "MISSING_TRANSFER",
                        gap.callEventId(),
                        gap.sourceEventId(),
                        gap.field(),
                        gap.reference()));
            }
        }
        return new BackwardTrace(
                focus,
                target.type(),
                List.copyOf(ancestors),
                List.copyOf(supporting),
                List.copyOf(side),
                List.copyOf(edges),
                List.copyOf(gaps));
    }

    private void link(UUID source, Stored target, Kind kind) {
        var prior = h.byId().get(source);
        guard(prior != null && prior.event().eventNo() < target.event().eventNo(), 422, "UNTRUSTED_EVIDENCE");
        edges.add(new Relation(source, target.id(), kind));
    }

    private void connect(Stored s) {
        var parent = s.event().parentEventId();
        switch (s.type()) {
            // The stored parent of REQUEST is the previous journal entry, not a dependency.
            case "REQUEST" -> link(h.root().id(), s, REQUEST_CONTEXT);
            case "DECLARE", "AUTHORIZE", "REVOKE" -> link(parent, s, AUTHORIZATION);
            case "RECONFIRM" -> {
                var grant = grants.get(id(s.reply(), "authorizationId"));
                guard(grant != null && s.version(grant.event().authorizationVersion()), 422, "UNTRUSTED_EVIDENCE");
                link(grant.id(), s, AUTHORIZATION);
                link(parent, s, CONFIRMS);
            }
            case "SUBGRANT" -> link(parent, s, DELEGATION_PARENT);
            case "DELEGATE", "RETRY", "END" -> {
                link(parent, s, h.byId().get(parent).type().equals("SUBGRANT") ? CREDENTIAL_USED : RUN);
                if (s.type().equals("RETRY")) retry(s);
            }
            case "ACCEPT" -> registration(s);
            case "ACK" -> link(parent, s, ACKNOWLEDGEMENT);
            case "RECEIVED", "OBSERVED" -> {
                link(parent, s, INVOCATION);
                for (var ref : s.body().get("inputs"))
                    link(id(ref, "event"), s, s.type().equals("RECEIVED") ? INPUT_RECEIVED : CONTEXT_OBSERVED);
            }
            case "CONFLICT" -> link(parent, s, CONFLICT);
            case "VERDICT" -> {
                link(parent, s, QUERY);
                link(calls.get(s.attempt()).id(), s, INVOCATION);
            }
            case "INGEST", "DECISION" -> link(parent, s, INVOCATION);
            case "RETURN", "FAILURE", "EXEC_REQ", "EXEC_RESULT" -> {
                link(parent, s, INVOCATION);
                if (s.type().equals("EXEC_RESULT"))
                    link(h.bindings().receipt(s.id()).verdictEventId(), s, EXECUTION_BASIS);
                inputs(s, calls.get(s.attempt()));
            }
        }
    }

    private void registration(Stored call) {
        var start = h.byId().get(call.event().parentEventId());
        var run = h.byId()
                .get(com.agenttrust.ledger.Delegation.runId(
                        h.byId().get(start.event().parentEventId())));
        var ticket = call.reply();
        guard(
                start.attempt().equals(call.attempt())
                        && run.version(call.event().authorizationVersion())
                        && id(ticket, "mandateId").equals(id(run.reply(), "mandateId"))
                        && id(ticket, "authorizationId").equals(id(run.reply(), "authorizationId")),
                422,
                "UNTRUSTED_EVIDENCE");
        link(start.id(), call, INVOCATION);
        for (var ref : call.meta().get("provided")) {
            var source = UUID.fromString(ref.asString());
            guard(h.byId().get(source).version(call.event().authorizationVersion()), 422, "UNTRUSTED_EVIDENCE");
            link(source, call, PROVIDED);
            if (h.action(call).kind().equals("execute")) link(source, call, EXECUTION);
        }
    }

    private void retry(Stored start) {
        var prior = h.byId().get(id(start.meta(), "retryOf"));
        link(prior.id(), start, RETRY_OF);
        if (!prior.type().equals("FAILURE")) {
            var first = calls.get(prior.attempt());
            link(first.id(), start, RETRY_OF);
            var replacement = results.get(start.attempt());
            if (replacement != null && replacement.type().equals("RETURN"))
                silentRetries.put(first.id(), replacement.id());
        }
    }

    private void inputs(Stored result, Stored call) {
        var used = new HashSet<UUID>();
        var decision = h.action(call).kind().equals("decide");
        for (var ref : result.meta().get("used")) {
            var source = UUID.fromString(ref.asString());
            used.add(source);
            link(source, result, DATA);
            if (decision) link(source, result, DECISION);
            if (ref.equals(result.meta().get("selected"))) link(source, result, SELECTED);
            // The marker and RETURN represent one signed result, persisted atomically.
            if (result.type().equals("RETURN")) {
                var marker = h.byId().get(result.event().parentEventId());
                link(source, marker, decision ? DECISION : DATA);
                if (ref.equals(result.meta().get("selected"))) link(source, marker, SELECTED);
            }
        }
        for (var ref : call.meta().get("provided")) {
            var source = UUID.fromString(ref.asString());
            if (!used.contains(source)) link(source, result, UNUSED);
        }
    }
}
