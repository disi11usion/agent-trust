package com.agenttrust.ledger;

import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Registry.*;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.ledger.SettlementWire.*;
import com.agenttrust.protocol.Envelope;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;

/** Per-snapshot index over authenticated envelopes. No clock, signing key or current grant. */
public final class ExecutionBindings {
    public record Binding(UUID verdictEventId, UUID requestEventId, String conclusionDigest) {}

    public record Summary(
            UUID requestEventId,
            UUID conclusionId,
            UUID nonce,
            String conclusionDigest,
            long issuedAt,
            long expiresAt) {}

    private record Proof(Stored event, Conclusion signed) {}

    private final Map<String, Proof> byDigest = new HashMap<>();
    private final Map<UUID, Summary> summaries = new HashMap<>();
    private final Map<UUID, Binding> receipts = new HashMap<>();
    private final Map<UUID, UUID> latest = new HashMap<>();

    public Summary conclusion(UUID event) {
        return Objects.requireNonNull(summaries.get(event));
    }

    public Binding receipt(UUID event) {
        return Objects.requireNonNull(receipts.get(event));
    }

    public UUID latest(UUID request) {
        return latest.get(request);
    }

    void verify(TaskHistory h) {
        var calls = new HashMap<UUID, Stored>();
        var grants = new HashMap<Integer, UUID>();
        String prefix = PROFILE;
        for (var s : h.all) {
            var event = s.event();
            switch (s.type()) {
                case "AUTHORIZE" -> grants.put(event.authorizationVersion(), id(s.meta(), "authorizationId"));
                case "ACCEPT" -> calls.put(s.attempt(), s);
                case "VERDICT" -> {
                    var call = calls.get(s.attempt());
                    check(h.action(call).kind().equals("execute"));
                    register(
                            s,
                            call,
                            h.byId.get(event.parentEventId()),
                            grants.get(event.authorizationVersion()),
                            prefix);
                }
                case "EXEC_RESULT" -> {
                    var x = Envelope.JSON.treeToValue(s.body(), Execution.class);
                    var call = calls.get(s.attempt());
                    check(event.parentEventId().equals(call.id())
                            && s.version(x.authorizationVersion())
                            && s.action().equals(x.action())
                            && s.attempt().equals(x.attemptId())
                            && h.action(call).kind().equals("execute")
                            && s.meta().path("used").size() == 1
                            && x.requestId()
                                    .toString()
                                    .equals(s.meta().path("used").get(0).asString()));
                    var binding = resolve(call, h.byId.get(x.requestId()), s.agent(), x, event.eventNo());
                    receipts.put(s.id(), binding);
                }
            }
            // A conclusion signs the head BEFORE its own VERDICT was appended.
            prefix = s.historyHash();
        }
    }

    void register(Stored v, Stored call, Stored request, UUID grant, String prefix) {
        var c = Envelope.JSON.treeToValue(v.reply(), Conclusion.class);
        verifyCall(c, v, call, request, grant);
        VerdictReplay.verify(v, call, c);
        check(c.nonce().equals(id(v.body(), "nonce"))
                && c.nonce().equals(id(v.meta(), "messageKey"))
                && c.historyHash().equals(prefix)
                && c.value().equals(str(v.event().output(), "value"))
                && c.reasonCode().equals(str(v.event().output(), "reasonCode"))
                && c.expiresAt() > c.issuedAt()
                && c.expiresAt() <= num(call.reply(), "expiresAt")
                && c.expiresAt() <= c.issuedAt() + SettlementWire.TTL_MILLIS);
        // Hash the exact persisted platform reply, never a serialized record or decoded payload.
        var digest = sha256(v.response());
        check(byDigest.putIfAbsent(digest, new Proof(v, c)) == null);
        summaries.put(
                v.id(), new Summary(c.requestId(), c.conclusionId(), c.nonce(), digest, c.issuedAt(), c.expiresAt()));
        latest.put(request.id(), v.id());
    }

    private static void verifyCall(Conclusion c, Stored v, Stored call, Stored request, UUID grant) {
        var t = call.reply();
        var q = v.body();
        var input = call.body();
        check(c.taskId().equals(v.event().taskId())
                && c.taskId().equals(call.event().taskId())
                && c.taskId().equals(request.event().taskId())
                && c.taskId().equals(id(t, "taskId"))
                && c.taskId().equals(id(q, "taskId"))
                && c.taskId().equals(id(input, "taskId")));
        check(c.attemptId().equals(call.attempt())
                && c.attemptId().equals(v.attempt())
                && c.attemptId().equals(id(t, "attemptId"))
                && c.attemptId().equals(id(q, "attemptId"))
                && c.attemptId().equals(id(input, "attemptId"))
                && call.id().equals(id(t, "eventId")));
        check(request.type().equals("EXEC_REQ")
                && c.requestId().equals(request.id())
                && request.event().eventNo() < call.event().eventNo()
                && call.event().eventNo() < v.event().eventNo()
                && c.requestId().equals(id(q, "requestId"))
                && c.requestId().equals(v.event().parentEventId())
                && input.path("inputs").size() == 1
                && c.requestId().equals(id(input.get("inputs").get(0), "event"))
                && t.path("upstream").size() == 1
                && c.requestId().toString().equals(t.get("upstream").get(0).asString()));
        check(c.ticketDigest().equals(sha256(call.response()))
                && c.ticketDigest().equals(str(q, "ticketDigest"))
                && c.requestDigest().equals(requestDigest(input))
                && c.requestDigest().equals(str(t, "requestDigest"))
                && c.requestDigest().equals(str(q, "requestDigest")));
        check(c.authorizationId().equals(grant)
                && grant.equals(id(t, "authorizationId"))
                && c.authorizationVersion() == num(t, "authorizationVersion")
                && v.version(c.authorizationVersion())
                && request.version(c.authorizationVersion())
                && call.version(c.authorizationVersion()));
        check(c.action().equals(call.action())
                && c.action().equals(v.action())
                && c.action().equals(str(t, "action"))
                && c.action().equals(str(input, "action"))
                && v.agent().equals(str(t, "callee"))
                && v.agent().equals(str(input, "callee")));
    }

    Binding resolve(Stored call, Stored request, String actor, Execution x, long receiptNo) {
        var proof = byDigest.get(x.conclusionDigest());
        check(proof != null);
        var v = proof.event();
        var c = proof.signed();
        check(v.event().eventNo() < receiptNo
                && "TRUSTED".equals(c.value())
                && c.taskId().equals(x.taskId())
                && c.attemptId().equals(x.attemptId())
                && c.requestId().equals(x.requestId())
                && request.id().equals(x.requestId())
                && call.attempt().equals(x.attemptId())
                && v.agent().equals(actor)
                && c.ticketDigest().equals(x.ticketDigest())
                && c.requestDigest().equals(x.requestDigest())
                && c.authorizationId().equals(x.authorizationId())
                && c.authorizationVersion() == x.authorizationVersion()
                && c.action().equals(x.action())
                && request.content().equals(x.parameters())
                && c.issuedAt() <= x.executedAt()
                && x.executedAt() < c.expiresAt());
        return new Binding(v.id(), request.id(), x.conclusionDigest());
    }

    private static void check(boolean valid) {
        guard(valid, 403, "CONCLUSION");
    }
}
