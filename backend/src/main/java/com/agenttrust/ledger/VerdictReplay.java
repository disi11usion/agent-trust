package com.agenttrust.ledger;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.contract.Scope;
import com.agenttrust.ledger.DecisionEngine.Rule;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Decision metadata is covered by the same checkpoint as the exact conclusion envelope. */
public final class VerdictReplay {

    static final String ENGINE = "java-1";

    private static JsonNode policy(boolean legacy) {
        return obj(
                kv("policyVersion", legacy ? "60.1" : "60.2"),
                kv("engineVersion", ENGINE),
                kv(
                        "rules",
                        Arrays.stream(Rule.values())
                                .filter(r -> !legacy || r != Rule.DELEGATION && r != Rule.INPUT_PROOF)
                                .map(r -> obj(
                                        kv("id", r.name()),
                                        kv("predicate", r.definition),
                                        kv("code", r.code),
                                        kv("value", r.code == null ? "DEVIATION" : DecisionEngine.value(r.code))))
                                .toList()),
                kv("inactiveOrder", List.of("NOT_AUTHORIZED", "REVOKED", "EXPIRED")),
                kv("defaultMaxExecutions", Scope.DEFAULT_CAP),
                kv("maxConclusionMillis", SettlementWire.TTL_MILLIS));
    }

    private static final JsonNode POLICY = policy(false);
    static final String PREVIOUS = digest(policy(true));
    public static final String DIGEST = digest(POLICY);

    static ObjectNode context(TaskHistory h, Stored call, Stored request, long at, Evaluation.Decision checks) {
        return obj(
                kv("policy", POLICY),
                kv("policyDigest", DIGEST),
                kv("evaluationTime", at),
                kv("executionCallEventId", call.id()),
                kv("requestEventId", request.id()),
                kv("historyHash", h.head()),
                kv("authorizationId", id(call.reply(), "authorizationId")),
                kv("authorizationVersion", call.event().authorizationVersion()),
                kv("checks", checks));
    }

    static void verify(Stored v, Stored call, SettlementWire.Conclusion c) {
        var d = v.meta().get("decision");
        if (d == null) return;
        var policy = d.get("policy");
        require(digest(policy).equals(str(d, "policyDigest"))
                && !str(policy, "policyVersion").isBlank()
                && !str(policy, "engineVersion").isBlank()
                && c.issuedAt() == num(d, "evaluationTime")
                && call.id().equals(id(d, "executionCallEventId"))
                && c.requestId().equals(id(d, "requestEventId"))
                && c.historyHash().equals(str(d, "historyHash"))
                && c.authorizationId().equals(id(d, "authorizationId"))
                && c.authorizationVersion() == num(d, "authorizationVersion")
                && canonical(d.path("checks").path("outcome"))
                        .equals(canonical(v.event().output())));
    }

    // Walk each prefix once, after whole-history verification has completed.
    private final TaskHistory verified;
    private final TaskHistory prefix;

    public VerdictReplay(TaskHistory verified) {
        this.verified = verified;
        prefix = new TaskHistory(null, verified.task, verified.owner);
    }

    static String support(JsonNode context) {
        if (context == null) return "LEGACY_UNBOUND";
        if (!ENGINE.equals(str(context.get("policy"), "engineVersion"))) return "ENGINE_UNSUPPORTED";
        return Set.of(DIGEST, PREVIOUS).contains(str(context, "policyDigest")) ? null : "POLICY_UNAVAILABLE";
    }

    public ObjectNode project(Stored v) {
        var d = v.meta().get("decision");
        var c = v.reply();
        var result = obj(
                kv("historicalVerdict", obj(kv("value", str(c, "value")), kv("reasonCode", str(c, "reasonCode")))),
                kv("context", d),
                kv("currentPolicyDigest", DIGEST));
        var status = support(d);
        if (status != null) return result.put("status", status);
        var h = prefix;
        while (h.all.size() < v.event().eventNo() - 1) h.advance(verified, verified.all.get(h.all.size()));
        var request = h.byId.get(id(d, "requestEventId"));
        var call = h.byId.get(id(d, "executionCallEventId"));
        if (request == null || call == null || !h.inspections.containsKey(request.id()))
            return result.put("status", "INSUFFICIENT_EVIDENCE");
        require(h.head().equals(str(d, "historyHash")));
        boolean legacy = PREVIOUS.equals(str(d, "policyDigest"));
        var engine = new DecisionEngine(h, request, call, num(d, "evaluationTime"));
        var replay = engine.evaluate(legacy);
        result.put("policyChanged", legacy);
        if (legacy) result.set("currentPolicyOnHistoricalInputs", JSON.valueToTree(engine.evaluate()));
        result.set("historicalReplay", JSON.valueToTree(replay));
        boolean matches = canonical(result.get("historicalReplay")).equals(canonical(d.get("checks")));
        return result.put("status", matches ? "MATCH" : "MISMATCH");
    }
}
