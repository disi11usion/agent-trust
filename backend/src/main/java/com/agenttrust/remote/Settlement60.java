package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;

import com.agenttrust.contract.*;
import com.agenttrust.remote.Event60.Stored;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.*;

record Settlement60(History60 h, Stored call, Signed signed) {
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
        var decision = Evaluation.assess(h, request, call, h.find("CONFLICT", request.id()) != null);
        long now = System.currentTimeMillis(), until = Math.min(now + 2000, num(t, "expiresAt"));
        guard(until > now, 410, "EXPIRED");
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
                        Calls60.message("conclusion-request", nonce),
                        JSON.valueToTree(decision),
                        signed,
                        e -> sign(h.store.keys(), "conclusion", answer))
                .response();
    }

    byte[] receipt(Stored request) {
        var n = signed.data();
        var x = Envelope.JSON.treeToValue(n, SettlementWire.Execution.class);
        var proof = h.all.stream()
                .filter(s -> s.type().equals("VERDICT")
                        && s.attempt().equals(call.attempt())
                        && sha256(s.response()).equals(x.conclusionDigest()))
                .findFirst()
                .orElseThrow(() -> new Denied(403, "CONCLUSION"));
        var c = proof.reply();
        guard(
                "TRUSTED".equals(str(c, "value"))
                        && x.executedAt() >= num(c, "issuedAt")
                        && x.executedAt() < num(c, "expiresAt")
                        && x.executedAt() <= System.currentTimeMillis()
                        && x.authorizationId().equals(id(c, "authorizationId"))
                        && x.authorizationVersion() == num(c, "authorizationVersion")
                        && x.action().equals(call.action())
                        && x.parameters().equals(request.content()),
                403,
                "CONCLUSION");
        var old = h.all.stream()
                .filter(s -> s.type().equals("EXEC_RESULT") && request.id().equals(id(s.body(), "requestId")))
                .findFirst();
        if (old.isPresent()) {
            if (Arrays.equals(old.get().raw(), signed.raw())) return old.get().response();
            if (h.find("CONFLICT", request.id()) == null)
                h.append(
                        "CONFLICT",
                        signed.actor(),
                        call.action(),
                        request.id(),
                        request.id(),
                        obj("digest", sha256(signed.raw())),
                        obj(),
                        null,
                        null);
            return null;
        }
        return new Results60(h, call, signed)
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
