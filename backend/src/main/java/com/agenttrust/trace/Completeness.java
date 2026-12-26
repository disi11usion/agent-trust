package com.agenttrust.trace;

import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.ledger.*;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** One focus, three questions. In particular a side call can block admission without supplying data. */
record Completeness(TaskHistory h, BackwardTrace trace, JsonNode context, long at) {
    ObjectNode report() {
        var focus = h.byId().get(trace.focusEventId());
        int version = context.path("authorizationVersion").asInt(0);
        var request = context.hasNonNull("executionRequestEventId")
                ? h.byId().get(id(context, "executionRequestEventId"))
                : null;
        var execution = context.hasNonNull("callEventId") ? h.byId().get(id(context, "callEventId")) : null;
        var chain = new ArrayList<UUID>();
        var credential = execution == null
                ? focus
                : h.byId()
                        .get(h.byId()
                                .get(execution.event().parentEventId())
                                .event()
                                .parentEventId());
        while (credential != null && credential.type().equals("SUBGRANT")) {
            chain.addFirst(credential.id());
            credential = h.byId().get(credential.event().parentEventId());
        }
        if (execution != null && !h.action(execution).kind().equals("execute")) execution = null;
        var checks = request != null && version == h.version() ? Evaluation.evaluate(h, request, execution, at) : null;
        var basis = switch (focus.type()) {
            case "EXEC_RESULT" -> h.bindings().receipt(focus.id()).verdictEventId();
            case "VERDICT" -> focus.id();
            default -> null;
        };
        var actual = basis == null ? null : h.byId().get(basis);
        var eligibility = obj(
                kv(
                        "source",
                        request == null
                                ? "NOT_APPLICABLE"
                                : checks == null
                                        ? "SUPERSEDED"
                                        : execution == null ? "CURRENT_REQUEST" : "CURRENT_TICKET"),
                kv("policyDigest", VerdictReplay.DIGEST),
                kv("evaluationTime", checks == null ? null : at),
                kv("value", checks == null ? null : checks.outcome().value()),
                kv("reasonCode", checks == null ? null : checks.outcome().reasonCode()),
                kv("requestEventId", request == null ? null : request.id()),
                kv("verdictEventId", basis),
                kv("historicalVerdict", actual == null ? null : actual.event().output()),
                kv("historicalTime", actual == null ? null : num(actual.reply(), "issuedAt")),
                kv("blockingEvidenceRefs", checks == null ? List.of() : checks.blockingEvidenceRefs()));
        var path = new HashSet<>(trace.ancestorEventIds());
        path.add(focus.id());
        var used = request == null ? List.<Stored>of() : Evaluation.path(h, request);
        var issues = new ArrayList<ObjectNode>();
        boolean incomplete = false;
        for (var call : h.all()) {
            if (!call.type().equals("ACCEPT") || !call.version(version)) continue;
            var state = Evaluation.status(h, call, at);
            if (InputEvidence.missing(h, call)) {
                incomplete = true;
                issues.add(issue(
                        call,
                        "INPUT_PROOF",
                        path,
                        checks != null
                                        && checks.blockingEvidenceRefs().contains(call.id())
                                        && checks.matchedRuleIds().contains("INPUT_PROOF")
                                ? "BLOCKING"
                                : "OBSERVED"));
            }
            if (!Evaluation.unresolved(state)) continue;
            boolean retry = state.equals("UNKNOWN") && Evaluation.explained(h, call, used);
            boolean outstanding = state.equals("AWAITING_RECEIPT");
            var target = outstanding ? id(call.body().get("inputs").get(0), "event") : call.id();
            boolean blocks = checks != null
                    && checks.matchedRuleIds().contains(outstanding ? "RECEIPTS" : "CALLS")
                    && checks.blockingEvidenceRefs().contains(target);
            incomplete |= !retry;
            issues.add(issue(call, state, path, retry ? "EXEMPT_RETRY" : blocks ? "BLOCKING" : "OBSERVED"));
        }
        return obj(
                kv("focusEventId", focus.id()),
                kv("authorizationVersion", version == 0 ? null : version),
                kv("delegationEventIds", chain),
                kv(
                        "path",
                        obj(
                                kv("status", trace.gaps().isEmpty() ? "COMPLETE" : "INCOMPLETE"),
                                kv("issues", trace.gaps()))),
                kv(
                        "authorizationScope",
                        obj(
                                kv("status", version == 0 ? "NOT_APPLICABLE" : incomplete ? "INCOMPLETE" : "COMPLETE"),
                                kv("issues", issues))),
                kv("executionEligibility", eligibility));
    }

    private static ObjectNode issue(Stored call, String state, Set<UUID> path, String disposition) {
        return obj(
                kv("eventId", call.id()),
                kv("attemptId", call.attempt()),
                kv("caller", call.agent()),
                kv("callee", str(call.body(), "callee")),
                kv("reason", state),
                kv("onCausalPath", path.contains(call.id())),
                kv("disposition", disposition));
    }
}
