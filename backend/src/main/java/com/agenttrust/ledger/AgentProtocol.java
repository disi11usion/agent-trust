package com.agenttrust.ledger;

import static com.agenttrust.contract.Contract.JSON;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Registry.*;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.persistence.EventRepository;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;

@Service
public record AgentProtocol(
        MandateService service, TaskDeclarations declarations, EventRepository events, TransactionTemplate tx) {
    public record Response(int status, byte[] body) {}

    public Response reject(String kind, byte[] raw, int status, String reason) {
        events.reject(kind, Arrays.copyOf(raw, Math.min(32768, raw.length)), reason);
        return new Response(status, JSON.writeValueAsBytes(Map.of("reason", reason)));
    }

    public Response receive(String kind, byte[] raw) {
        try {
            if (kind.equals("agent-manifest"))
                return new Response(200, service.manifests().receive(raw));
            var signed = service.journal().registry().open(kind, raw);
            var response = tx.execute(_ -> process(kind, signed));
            if (response == null) return reject(kind, raw, 409, "EXECUTION_CONFLICT");
            return new AgentProtocol.Response(200, response);
        } catch (Denied d) {
            return reject(kind, raw, d.status, d.getMessage());
        } catch (IllegalArgumentException | NullPointerException | JacksonException | ArithmeticException ex) {
            return reject(kind, raw, 400, "CONTRACT_VIOLATION");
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
                    case "delegation-request" -> "delegationId";
                    case "input-receipt", "context-observation" -> "messageId";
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
        var inactive = h.inactiveReason();
        if (!settlement && inactive != null) throw new Denied(410, inactive);
        if (kind.equals("delegation-request")) return calls.delegate(key);
        if (kind.equals("call-intent")) return calls.register(key);
        if (kind.equals("run-end")) return calls.end();
        var call = h.find("ACCEPT", id(n, "attemptId"));
        guard(call != null && sha256(call.response()).equals(str(n, "ticketDigest")), 403, "TICKET");
        if (settlement) return new ExecutionSettlement(h, call, signed).process(kind.equals("execution-receipt"));
        guard(call.version(h.version) && System.currentTimeMillis() < num(call.reply(), "expiresAt"), 410, "EXPIRED");
        if (kind.equals("input-receipt") || kind.equals("context-observation"))
            return InputEvidence.record(h, call, signed, kind);
        return kind.equals("call-ack") ? calls.acknowledge(call) : new CallResults(h, call, signed).result();
    }
}
