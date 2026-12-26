package com.agenttrust.ledger;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Registry.*;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.protocol.Envelope;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;

record ExecutionSettlement(TaskHistory h, Stored call, Signed signed) {
    byte[] process(boolean execute) {
        var n = signed.data();
        var request = h.byId.get(id(n, "requestId"));
        var t = call.reply();
        guard(
                signed.actor().equals(str(t, "callee"))
                        && h.action(call).kind().equals("execute")
                        && request != null
                        && request.type().equals("EXEC_REQ")
                        && id(call.body().get("inputs").get(0), "event").equals(request.id())
                        && str(n, "requestDigest").equals(str(t, "requestDigest")),
                403,
                "BINDING");
        if (execute) return receipt(request);
        var nonce = id(n, "nonce");
        keys(n, "taskId attemptId requestId ticketDigest requestDigest nonce");
        guard(
                h.all.stream()
                                .filter(s -> s.type().equals("VERDICT")
                                        && s.attempt().equals(call.attempt()))
                                .count()
                        < 3,
                409,
                "NONCE_LIMIT");
        long now = System.currentTimeMillis(), until = Math.min(now + SettlementWire.TTL_MILLIS, num(t, "expiresAt"));
        guard(until > now, 410, "EXPIRED");
        var checks = Evaluation.evaluate(h, request, call, now);
        var decision = checks.outcome();
        var meta = AgentCalls.message("conclusion-request", nonce);
        meta.set("decision", VerdictReplay.context(h, call, request, now, checks));
        var answer = new SettlementWire.Conclusion(
                h.task,
                call.attempt(),
                request.id(),
                sha256(call.response()),
                str(t, "requestDigest"),
                id(t, "authorizationId"),
                call.event().authorizationVersion(),
                call.action(),
                nonce,
                UUID.randomUUID(),
                decision.value(),
                decision.reasonCode(),
                h.head(),
                now,
                until);
        return h.append(
                        "VERDICT",
                        signed.actor(),
                        call.action(),
                        request.id(),
                        call.attempt(),
                        meta,
                        JSON.valueToTree(decision),
                        signed,
                        e -> sign(h.store.keys(), "conclusion", answer))
                .response();
    }

    byte[] receipt(Stored request) {
        var n = signed.data();
        var x = Envelope.JSON.treeToValue(n, SettlementWire.Execution.class);
        h.bindings.resolve(call, request, signed.actor(), x, h.all.size() + 1L);
        // Admission alone checks the wall clock. Late reports may describe past executions.
        guard(x.executedAt() <= System.currentTimeMillis(), 403, "CONCLUSION");
        var old = h.execution(request.id());
        if (old != null) {
            if (Arrays.equals(old.raw(), signed.raw())) return old.response();
            if (h.find("CONFLICT", request.id()) == null)
                h.append(
                        "CONFLICT",
                        signed.actor(),
                        call.action(),
                        request.id(),
                        request.id(),
                        obj(kv("digest", sha256(signed.raw()))),
                        obj(),
                        null,
                        null);
            return null;
        }
        return new CallResults(h, call, signed)
                .recordResult(
                        true,
                        e -> sign(
                                h.store.keys(),
                                "execution-ack",
                                new SettlementWire.Acknowledgement(
                                        h.task, request.id(), id(n, "executionId"), e.id(), sha256(signed.raw()))))
                .response();
    }
}
