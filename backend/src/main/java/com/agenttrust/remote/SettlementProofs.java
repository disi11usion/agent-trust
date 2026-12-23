package com.agenttrust.remote;

import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.remote.IntakeProtocol.*;
import static com.agenttrust.remote.SettlementWire.*;

import com.agenttrust.evidence.*;
import java.util.*;
import org.springframework.stereotype.Component;

/** Detached merchant proofs are re-opened on every read, even on a platform signature cache hit. */
@Component
record SettlementProofs(IntakeProtocol protocol, SettlementStore store) {
    static String executor(String action) {
        return "EXEC_BOOK".equals(action) ? "Calendar" : "Merchant";
    }

    String signer(byte[] raw) {
        var env = Envelope.JSON.readValue(raw, Envelope.class);
        return protocol.keys().signer(env.keyId());
    }

    <T> T merchant(String kind, byte[] raw, Class<T> type) {
        byte[] bytes;
        try {
            var env = Envelope.JSON.readValue(raw, Envelope.class);
            var role = protocol.keys().signer(env.keyId());
            check(Set.of("Merchant", "Calendar").contains(role), 401, "SIGNATURE");
            bytes = protocol.signatures().agent(kind, env, protocol.keys().get(role, env.keyId()));
        } catch (RuntimeException invalid) {
            throw new Reject(401, "SIGNATURE");
        }
        var message = Objects.requireNonNull(Envelope.JSON.readValue(bytes, type));
        if (message instanceof Execution e) check(signer(raw).equals(executor(e.action())), 403, "IDENTITY");
        return message;
    }

    <T> T platform(String kind, byte[] raw, Class<T> type) {
        return protocol.open(kind, Envelope.JSON.readValue(raw, Envelope.class), type);
    }

    static void bind(Query q, IntakeProofs.Binding call, Evidence request) {
        var t = call.ticket();
        check(
                request != null
                        && request.eventType() == EXEC_REQ
                        && request.taskId().equals(q.taskId())
                        && request.id().toString().equals(call.start().input().get("requestId"))
                        && request.requestHash().equals(call.start().input().get("requestHash"))
                        && t.authorizationId().equals(request.authorizationId())
                        && t.taskId().equals(q.taskId())
                        && t.attemptId().equals(q.attemptId())
                        && call.digest().equals(q.ticketDigest())
                        && t.requestDigest().equals(q.requestDigest())
                        && executor(t.action()).equals(t.callee())
                        && t.action()
                                .equals(
                                        switch (request.action()) {
                                            case "PAY" -> "EXEC_PAY";
                                            case "BOOK_MEETING" -> "EXEC_BOOK";
                                            case "CREATE_ORDER" -> "EXEC_ORDER";
                                            default -> throw new Reject(403, "ACTION");
                                        })
                        && q.nonce() != null
                        && !q.nonce().equals(new UUID(0, 0)),
                403,
                "BINDING");
    }

    static void execution(Execution e, Conclusion c, byte[] signed, Evidence request) {
        check(
                "TRUSTED".equals(c.value())
                        && c.taskId().equals(e.taskId())
                        && c.attemptId().equals(e.attemptId())
                        && c.requestId().equals(e.requestId())
                        && request.id().equals(e.requestId())
                        && c.authorizationId().equals(e.authorizationId())
                        && c.authorizationVersion() == e.authorizationVersion()
                        && c.action().equals(e.action())
                        && c.ticketDigest().equals(e.ticketDigest())
                        && c.requestDigest().equals(e.requestDigest())
                        && sha256(signed).equals(e.conclusionDigest())
                        && request.output().equals(e.parameters())
                        && RoleWire.digest(List.of(e.parameters())).equals(c.requestDigest())
                        && e.executionId() != null
                        && !e.executionId().equals(new UUID(0, 0))
                        && e.executedAt() >= c.issuedAt()
                        && e.executedAt() < c.expiresAt(),
                403,
                "EXECUTION_BINDING");
    }

    void verify(EvidenceGraph graph, Map<UUID, IntakeProofs.Binding> calls, Set<UUID> covered) {

        var signed = new HashMap<UUID, SettlementStore.VerdictRow>();
        for (var row : store.verdicts(graph.taskId)) {
            if (row.eventId() == null) continue;
            var q = merchant("conclusion-request", row.queryBody(), Query.class);
            var call = calls.get(q.attemptId());
            var request = graph.nodes.get(q.requestId());
            bind(q, call, request);
            var t = call.ticket();
            valid(t.callee().equals(signer(row.queryBody())));
            var v = graph.nodes.get(row.eventId());
            var c = platform("conclusion", row.response(), Conclusion.class);
            valid(row.nonce().equals(q.nonce())
                    && row.attemptId().equals(q.attemptId())
                    && row.requestId().equals(q.requestId())
                    && row.conclusionId().equals(c.conclusionId())
                    && v.eventType() == VERDICT
                    && request.id().equals(v.parentEventId())
                    && q.attemptId().equals(v.attemptId())
                    && q.taskId().equals(c.taskId())
                    && q.requestId().equals(c.requestId())
                    && q.attemptId().equals(c.attemptId())
                    && q.ticketDigest().equals(c.ticketDigest())
                    && q.requestDigest().equals(c.requestDigest())
                    && q.nonce().equals(c.nonce())
                    && t.action().equals(c.action())
                    && t.authorizationId().equals(c.authorizationId())
                    && t.authorizationVersion() == c.authorizationVersion()
                    && c.value().equals(v.output().get("value"))
                    && c.reasonCode().equals(v.output().get("reasonCode"))
                    && c.conclusionId().toString().equals(v.output().get("conclusionId"))
                    && sha256(row.queryBody()).equals(v.input().get("wireDigest"))
                    && sha256(row.response()).equals(v.output().get("conclusionDigest"))
                    && c.historyHash()
                            .equals(graph.timeline
                                    .get(Math.toIntExact(v.eventNo()) - 2)
                                    .historyHash()));
            if (c.value().equals("TRUSTED")) {
                valid(t.inScope()
                        && c.issuedAt() >= t.issuedAt()
                        && c.expiresAt() > c.issuedAt()
                        && c.expiresAt() <= Math.min(c.issuedAt() + 2000, t.expiresAt())
                        && RoleWire.digest(List.of(request.output())).equals(c.requestDigest())
                        && graph.timeline.stream()
                                .noneMatch(e -> e.eventType() == REVOKE
                                        && e.eventNo() < v.eventNo()
                                        && e.authorizationId().equals(v.authorizationId())));
            }
            signed.put(c.conclusionId(), row);
            valid(covered.add(v.id()));
        }
        for (var row : store.results(graph.taskId)) {
            var e = merchant("execution-receipt", row.receipt(), Execution.class);
            var verdict = signed.get(row.conclusionId());
            var c = platform("conclusion", verdict.response(), Conclusion.class);
            var request = graph.nodes.get(row.requestId());
            execution(e, c, verdict.response(), request);
            var node = graph.nodes.get(row.eventId());
            var ack = platform("execution-ack", row.response(), Acknowledgement.class);
            valid(node.eventType() == EXEC_RESULT
                    && verdict.eventId().equals(node.parentEventId())
                    && row.executionId().equals(e.executionId())
                    && e.attemptId().equals(node.attemptId())
                    && node.output().equals(output(e))
                    && sha256(row.receipt()).equals(node.input().get("wireDigest"))
                    && ack.equals(new Acknowledgement(
                            graph.taskId, request.id(), e.executionId(), node.id(), sha256(row.receipt()))));
            valid(covered.add(node.id()));
        }
        for (var conflict : store.conflicts(graph.taskId)) {
            var e = merchant("execution-receipt", conflict.receipt(), Execution.class);
            var verdict = signed.values().stream()
                    .filter(v -> sha256(v.response()).equals(e.conclusionDigest()))
                    .findFirst()
                    .orElseThrow();
            var c = platform("conclusion", verdict.response(), Conclusion.class);
            execution(e, c, verdict.response(), graph.nodes.get(conflict.requestId()));
            valid(graph.timeline.stream()
                    .anyMatch(v -> v.eventType() == EXEC_RESULT
                            && conflict.requestId().toString().equals(v.input().get("requestId"))
                            && !sha256(conflict.receipt()).equals(v.input().get("wireDigest"))));
            graph.executionConflicts.add(conflict.requestId());
        }
    }

    static Map<String, String> output(Execution e) {
        var out = new HashMap<>(e.parameters());
        out.put(
                switch (e.action()) {
                    case "EXEC_ORDER" -> "orderId";
                    case "EXEC_BOOK" -> "bookingId";
                    default -> "paymentId";
                },
                e.executionId().toString());
        out.put("executionId", e.executionId().toString());
        out.put("executedAt", Long.toString(e.executedAt()));
        return out;
    }
}
