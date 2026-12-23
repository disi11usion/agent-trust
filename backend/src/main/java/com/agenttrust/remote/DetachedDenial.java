package com.agenttrust.remote;

import static com.agenttrust.remote.IntakeProtocol.*;
import static com.agenttrust.remote.SettlementWire.*;

import com.agenttrust.evidence.*;
import java.util.*;

/** Failure-only response for a damaged history. No fallback path can sign a positive decision. */
record DetachedDenial(IntakeProtocol protocol, IntakeStore intake, SettlementStore store) {
    byte[] reject(Query q, byte[] raw, Evidence start, Evidence request, String history, boolean cached) {
        check(
                start != null
                        && request != null
                        && SettlementProofs.executor(start.action()).equals(start.agentId())
                        && q.requestId().toString().equals(start.input().get("requestId")),
                403,
                "BINDING");
        long now = System.currentTimeMillis();
        long expires = Math.min(now + 2000, Long.parseLong(start.input().get("expiresAt")));
        var denial = new Conclusion(
                q.taskId(),
                q.attemptId(),
                q.requestId(),
                q.ticketDigest(),
                q.requestDigest(),
                start.authorizationId(),
                start.authorizationVersion(),
                start.action(),
                q.nonce(),
                UUID.randomUUID(),
                "DEVIATION",
                "UNTRUSTED_EVIDENCE",
                history,
                now,
                expires);
        byte[] answer = protocol.sign("conclusion", denial);
        intake.reject("conclusion-request", raw, denial.reasonCode());
        if (!cached) store.save(denial, raw, answer, null);
        return answer;
    }

    boolean validReplay(SettlementStore.VerdictRow row, Query query) {
        try {
            var c = protocol.open(
                    "conclusion", Envelope.JSON.readValue(row.response(), Envelope.class), Conclusion.class);
            return row.eventId() == null
                    && c.value().equals("DEVIATION")
                    && row.conclusionId().equals(c.conclusionId())
                    && query.taskId().equals(c.taskId())
                    && query.attemptId().equals(c.attemptId())
                    && query.nonce().equals(c.nonce())
                    && query.requestId().equals(c.requestId())
                    && query.ticketDigest().equals(c.ticketDigest())
                    && query.requestDigest().equals(c.requestDigest());
        } catch (RuntimeException invalid) {
            return false;
        }
    }
}
