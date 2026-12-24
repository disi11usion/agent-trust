package com.agenttrust.ledger;

import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Registry.*;
import static com.agenttrust.protocol.Wire.*;

import java.util.*;

/** A damaged history may yield a signed negative answer only for a recoverable ticket. */
record UntrustedEvidenceResponse(EvidenceJournal journal) {
    byte[] respond(Signed signed) {
        var query = signed.data();
        var task = id(query, "taskId");
        var attempt = id(query, "attemptId");
        var raw = journal.events().ticket(task, attempt).orElseThrow(() -> new Denied(422, "UNTRUSTED_EVIDENCE"));
        var ticket = platform(journal.keys(), "call-ticket", raw);
        var target = id(query, "requestId");
        guard(
                task.equals(id(ticket, "taskId"))
                        && attempt.equals(id(ticket, "attemptId"))
                        && signed.actor().equals(str(ticket, "callee"))
                        && sha256(raw).equals(str(query, "ticketDigest"))
                        && str(ticket, "requestDigest").equals(str(query, "requestDigest"))
                        && ticket.path("upstream").size() == 1
                        && ticket.get("upstream").get(0).asString().equals(target.toString()),
                403,
                "BINDING");
        long now = System.currentTimeMillis(), end = Math.min(now + 2000, num(ticket, "expiresAt"));
        guard(end > now, 410, "EXPIRED");
        journal.events().reject("conclusion-request", signed.raw(), "UNTRUSTED_EVIDENCE");
        return sign(
                journal.keys(),
                "conclusion",
                new SettlementWire.Conclusion(
                        task,
                        attempt,
                        target,
                        sha256(raw),
                        str(ticket, "requestDigest"),
                        id(ticket, "authorizationId"),
                        Math.toIntExact(num(ticket, "authorizationVersion")),
                        str(ticket, "action"),
                        id(query, "nonce"),
                        UUID.randomUUID(),
                        "DEVIATION",
                        "UNTRUSTED_EVIDENCE",
                        "0".repeat(64),
                        now,
                        end));
    }
}
