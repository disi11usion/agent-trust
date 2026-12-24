package com.agenttrust.remote;

import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;

import java.util.*;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

@Component
record AgentProtocol(MandateService service, TaskDeclarations declarations) {
    record Response(int status, byte[] body) {}

    AgentProtocol.Response receive(String kind, byte[] raw) {
        var manifests = service.manifests();
        try {
            var signed = service.journal().registry().open(kind, raw);
            var response = service.tx().execute(_ -> process(kind, signed));
            if (response == null) return manifests.reject(kind, raw, 409, "EXECUTION_CONFLICT");
            return new AgentProtocol.Response(200, response);
        } catch (Denied d) {
            return manifests.reject(kind, raw, d.status, d.getMessage());
        } catch (IllegalArgumentException | NullPointerException | JacksonException | ArithmeticException ex) {
            return manifests.reject(kind, raw, 400, "CONTRACT_VIOLATION");
        }
    }

    byte[] process(String kind, Signed signed) {
        var n = signed.data();
        TaskHistory h;
        try {
            h = service.journal().load(id(n, "taskId"), null, true);
        } catch (Denied d) {
            if (d.status == 422 && kind.equals("conclusion-request"))
                return new UntrustedEvidenceResponse(service.journal()).respond(signed);
            throw d;
        }
        var key = id(
                n,
                switch (kind) {
                    case "run-end", "task-declaration" -> "mandateId";
                    case "conclusion-request" -> "nonce";
                    default -> "attemptId";
                });
        for (var s : h.all)
            if (s.raw() != null && str(s.meta(), "kind").equals(kind)) {
                if (Arrays.equals(s.raw(), signed.raw())) return s.response();
                if (!kind.equals("execution-receipt")
                        && key.equals(s.type().equals("DECLARE") ? s.attempt() : id(s.meta(), "messageKey")))
                    throw new Denied(409, "CONFLICT");
            }
        if (kind.equals("task-declaration")) return declarations.declare(h, signed);
        guard(h.authorization != null, 403, "MANDATE");
        var calls = new AgentCalls(service, h, signed);
        boolean settlement = kind.equals("conclusion-request") || kind.equals("execution-receipt");
        if (!settlement) guard(!h.revoked(), 410, "REVOKED");
        if (kind.equals("call-intent")) return calls.register(key);
        if (kind.equals("run-end")) return calls.end();
        var call = h.find("ACCEPT", id(n, "attemptId"));
        guard(call != null && sha256(call.response()).equals(str(n, "ticketDigest")), 403, "TICKET");
        if (settlement) return new ExecutionSettlement(h, call, signed).process(kind.equals("execution-receipt"));
        guard(call.version(h.version) && System.currentTimeMillis() < num(call.reply(), "expiresAt"), 410, "EXPIRED");
        return kind.equals("call-ack") ? calls.acknowledge(call) : new CallResults(h, call, signed).result();
    }
}
