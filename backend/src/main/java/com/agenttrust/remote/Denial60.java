package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;

import com.agenttrust.contract.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.*;

/** A damaged history may yield a signed negative answer only for a recoverable ticket. */
record Denial60(Journal60 journal) {
    byte[] respond(Signed signed) {
        var query = signed.data();
        var task = id(query, "taskId");
        var attempt = id(query, "attemptId");
        var raw = journal.db()
                .sql("""
 select signed_reply from execution_events where task_id=:t and attempt_id=:a and event_type='ACCEPT'
 """)
                .param("t", task)
                .param("a", attempt)
                .query((rs, i) -> rs.getBytes(1))
                .optional()
                .orElseThrow(() -> new Denied(422, "UNTRUSTED_EVIDENCE"));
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
        journal.db()
                .sql(
                        "insert into evidence_rejections(kind,raw_body,reason) values('conclusion-request',:raw,'UNTRUSTED_EVIDENCE')")
                .param("raw", signed.raw())
                .update();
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
