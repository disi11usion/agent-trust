package com.agenttrust.trace;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.protocol.Wire.*;
import static com.agenttrust.trace.AuthorizationIndex.ref;

import com.agenttrust.contract.Review;
import com.agenttrust.ledger.Evaluation;
import com.agenttrust.ledger.TaskHistory;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;
import tools.jackson.databind.node.ObjectNode;

/** Public, read-only history. No permit envelopes, credentials, or proposal parameters. */
final class AuthorizationHistory {
    private final AuthorizationIndex index;
    private final Map<UUID, Version> versions = new LinkedHashMap<>();
    private final Map<UUID, Application> applications = new HashMap<>();

    private record Application(
            UUID proposalCallEventId,
            List<UUID> executionCallEventIds,
            List<UUID> verdictEventIds,
            List<UUID> confirmationEventIds,
            List<UUID> conflictEventIds,
            UUID receiptEventId,
            UUID basisEventId) {}

    private static final class Version {
        final Set<String> called = new LinkedHashSet<>(), used = new HashSet<>(), results = new LinkedHashSet<>();
        final List<UUID> events = new ArrayList<>(),
                proposals = new ArrayList<>(),
                receipts = new ArrayList<>(),
                gaps = new ArrayList<>(),
                mandates = new ArrayList<>(),
                conflicts = new ArrayList<>();
    }

    AuthorizationHistory(TaskHistory h) {
        index = new AuthorizationIndex(h);
        for (var g : index.versions.values()) versions.put(g.id(), new Version());
        var receipts = new HashMap<UUID, Stored>();
        for (var s : h.all())
            if (s.type().equals("EXEC_RESULT"))
                receipts.put(h.bindings().receipt(s.id()).requestEventId(), s);
        for (var s : h.all()) {
            switch (s.type()) {
                case "EXEC_REQ" -> {
                    var receipt = receipts.get(s.id());
                    applications.put(
                            s.id(),
                            new Application(
                                    index.calls.get(s.attempt()).id(),
                                    new ArrayList<>(),
                                    new ArrayList<>(),
                                    new ArrayList<>(),
                                    new ArrayList<>(),
                                    ref(receipt),
                                    receipt == null
                                            ? null
                                            : h.bindings().receipt(receipt.id()).verdictEventId()));
                }
                case "ACCEPT" -> {
                    if (h.action(s).kind().equals("execute"))
                        applications
                                .get(executionRequest(s))
                                .executionCallEventIds
                                .add(s.id());
                }
                case "VERDICT" ->
                    applications.get(index.parent(s).id()).verdictEventIds.add(s.id());
                case "RECONFIRM" ->
                    applications.get(index.parent(s).id()).confirmationEventIds.add(s.id());
                case "CONFLICT" ->
                    applications.get(index.parent(s).id()).conflictEventIds.add(s.id());
            }
        }
    }

    private UUID executionRequest(Stored call) {
        return id(call.body().get("inputs").get(0), "event");
    }

    boolean afterRevocation(Stored receipt) {
        var revocation = index.revocations.get(index.grant(receipt).id());
        return revocation != null
                && revocation.event().eventNo() < receipt.event().eventNo();
    }

    String executionTiming(Stored receipt) {
        var revoked = index.revocations.get(index.grant(receipt).id());
        // Later revocations must not change the historical receipt projection.
        if (!afterRevocation(receipt)) return "NOT_REVOKED_AT_RECEIPT";
        long reported = num(receipt.body(), "executedAt");
        long at = revoked.event().at();
        return reported < at ? "BEFORE" : reported > at ? "AFTER" : "SAME_MILLISECOND";
    }

    void declaration(Stored s, ObjectNode d) {
        d.put("eventId", s.id().toString());
        d.put("userRequestEventId", index.parent(s).id().toString());
        d.set("authorizationEventId", JSON.valueToTree(ref(index.activated.get(s.id()))));
        d.set("supersededByEventId", JSON.valueToTree(ref(index.superseded.get(s.id()))));
    }

    private ObjectNode action(Stored s) {
        if (s == null) return null;
        var m = s.client();
        var replacement = maybe(s.meta(), "supersededBy");
        return obj(
                kv("evidence", m != null ? "CLIENT_SIGNED" : replacement != null ? "SUPERSEDED" : "PLATFORM_RECORDED"),
                kv("clientId", maybe(s.meta(), "clientId")),
                kv("messageDigest", m != null ? m.fingerprint() : replacement),
                kv("issuedAt", m == null ? null : num(m.data(), "issuedAt")));
    }

    void record(Stored s, ObjectNode row) {
        if (s.type().matches("ROOT|REQUEST|AUTHORIZE|RECONFIRM|REVOKE")) row.set("userAction", action(s));
        var g = index.grant(s);
        if (g == null) return;
        var v = versions.get(g.id());
        v.events.add(s.id());
        row.put("effectiveAuthorizationVersion", g.event().authorizationVersion());
        switch (s.type()) {
            case "AUTHORIZE", "RECONFIRM" -> {
                v.mandates.add(s.id());
                row.set(
                        "mandate",
                        obj(
                                kv("mandateId", id(s.reply(), "mandateId")),
                                kv("expiresAt", num(s.reply(), "expiresAt")),
                                kv(
                                        "confirmedRequestEventId",
                                        s == g ? null : index.parent(s).id()),
                                kv("requestHash", s.meta().get("requestHash"))));
            }
            case "ACCEPT" -> {
                v.called.add(str(row, "callee"));
                if (Evaluation.unresolved(str(row, "state"))) v.gaps.add(s.id());
                row.set(
                        "ticket",
                        obj(
                                kv("mandateEventId", index.run(s).id()),
                                kv("mandateId", id(s.reply(), "mandateId")),
                                kv("issuedAt", num(s.reply(), "issuedAt")),
                                kv("expiresAt", num(s.reply(), "expiresAt"))));
            }
            case "RETURN" -> v.results.add(s.id().toString());
            case "EXEC_REQ" -> {
                v.proposals.add(s.id());
                row.set("application", JSON.valueToTree(applications.get(s.id())));
            }
            case "EXEC_RESULT" -> v.receipts.add(s.id());
            case "CONFLICT" -> v.conflicts.add(s.id());
        }
        for (var source : s.meta().path("used")) v.used.add(source.asString());
    }

    List<ObjectNode> snapshot(long now) {
        return index.versions.values().stream()
                .map(g -> {
                    var v = versions.get(g.id());
                    var d = index.parent(g);
                    var revoked = index.revocations.get(g.id());
                    var plan = strings(d.body().get("plan"), ".+");
                    return obj(
                            kv("userAction", action(g)),
                            kv("revocationAction", action(revoked)),
                            kv(
                                    "confirmations",
                                    v.mandates.stream()
                                            .skip(1)
                                            .map(id -> obj(
                                                    kv("eventId", id),
                                                    kv(
                                                            "userAction",
                                                            action(index.h
                                                                    .byId()
                                                                    .get(id)))))
                                            .toList()),
                            kv("authorizationEventId", g.id()),
                            kv("authorizationId", id(g.meta(), "authorizationId")),
                            kv("authorizationVersion", g.event().authorizationVersion()),
                            kv("declarationVersion", num(d.body(), "version")),
                            kv("declarationEventId", d.id()),
                            kv("declarationDigest", str(g.meta(), "declarationDigest")),
                            kv("userRequestEventId", index.parent(d).id()),
                            kv("authorizedAt", g.event().at()),
                            kv("expiresAt", num(g.meta(), "expiresAt")),
                            kv("expired", expired(g, now)),
                            kv("catalogDigest", str(g.meta(), "catalogDigest")),
                            kv("revocationEventId", ref(revoked)),
                            kv(
                                    "revokedAt",
                                    revoked == null ? null : revoked.event().at()),
                            kv("successorEventId", ref(index.successors.get(g.id()))),
                            kv("mandateEventIds", v.mandates),
                            kv("proposalEventIds", v.proposals),
                            kv("receiptEventIds", v.receipts),
                            kv("conflictEventIds", v.conflicts),
                            kv("eventIds", v.events),
                            kv("plan", plan),
                            kv("called", v.called),
                            kv("missingAgents", Review.diff(plan, v.called)),
                            kv("extraAgents", Review.diff(v.called, plan)),
                            kv("unused", Review.diff(v.results, v.used)),
                            kv("gaps", v.gaps));
                })
                .toList();
    }

    static boolean expired(Stored grant, long now) {
        return num(grant.meta(), "expiresAt") <= now;
    }

    ObjectNode context(UUID focus) {
        var s = index.h.byId().get(focus);
        var g = index.grant(s);
        if (g == null) {
            var request = s.type().equals("DECLARE") ? index.parent(s) : s;
            return obj(
                    kv("focusEventId", focus),
                    kv("userRequestEventId", request.id()),
                    kv("declarationEventId", s.type().equals("DECLARE") ? s.id() : null));
        }
        var d = index.parent(g);
        var call = s.type()
                        .matches(
                                "DELEGATE|RETRY|ACCEPT|ACK|RECEIVED|OBSERVED|RETURN|FAILURE|DECISION|INGEST|EXEC_REQ|VERDICT|EXEC_RESULT")
                ? index.calls.get(s.attempt())
                : null;
        var run = call != null
                ? index.run(call)
                : switch (s.type()) {
                    case "AUTHORIZE", "RECONFIRM" -> s;
                    case "END" -> index.parent(s);
                    default -> null;
                };
        UUID request = switch (s.type()) {
            case "EXEC_REQ" -> s.id();
            case "VERDICT", "RECONFIRM", "CONFLICT" -> index.parent(s).id();
            case "EXEC_RESULT" -> index.h.bindings().receipt(s.id()).requestEventId();
            default -> call != null && index.h.action(call).kind().equals("execute") ? executionRequest(call) : null;
        };
        var app = applications.get(request);
        var receipt = app == null ? null : index.h.byId().get(app.receiptEventId);
        // A request may have several confirmations. Only the ticket on the actual
        // receipt can tie a particular confirmation to an execution.
        if (receipt != null && s.type().equals("RECONFIRM")) {
            var execution = index.calls.get(receipt.attempt());
            if (index.run(execution) == s) call = execution;
            else receipt = null;
        }
        if (receipt != null
                && (s.type().equals("VERDICT") && !s.id().equals(app.basisEventId)
                        || call != null
                                && !s.type().equals("EXEC_REQ")
                                && !receipt.attempt().equals(call.attempt()))) receipt = null;
        return obj(
                kv("focusEventId", focus),
                kv("userAction", action(s.type().equals("REVOKE") ? s : run == null ? g : run)),
                kv("grantAction", action(g)),
                kv("revocationAction", action(index.revocations.get(g.id()))),
                kv("authorizationEventId", g.id()),
                kv("authorizationId", id(g.meta(), "authorizationId")),
                kv("authorizationVersion", g.event().authorizationVersion()),
                kv("declarationEventId", d.id()),
                kv("declarationVersion", num(d.body(), "version")),
                kv("userRequestEventId", index.parent(d).id()),
                kv("callEventId", ref(call)),
                kv("mandateEventId", ref(run)),
                kv("mandateId", run == null ? null : id(run.reply(), "mandateId")),
                kv(
                        "directConfirmationEventId",
                        run != null
                                        && run.type().equals("RECONFIRM")
                                        && index.parent(run).id().equals(request)
                                ? run.id()
                                : null),
                kv("executionRequestEventId", request),
                kv("verdictEventId", s.type().equals("VERDICT") ? focus : receipt == null ? null : app.basisEventId),
                kv("receiptEventId", ref(receipt)));
    }
}
