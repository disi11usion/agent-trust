package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;

import com.agenttrust.contract.*;
import com.agenttrust.remote.EvidenceEvent.Stored;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@Component
record MandateService(
        EvidenceJournal journal,
        Manifests manifests,
        TransactionTemplate tx,
        @Value("${agenttrust.entry-agent}") String entry,
        @Value("${agenttrust.orchestrator-agent}") String orchestrator) {
    JsonNode permit(TaskHistory h, Stored s) {
        return obj(kv("taskId", h.task), kv("mandate", encode(s.response())), kv("purpose", str(s.reply(), "purpose")));
    }

    Map<String, String> live() {
        var catalog = new TreeMap<String, String>();
        long now = System.currentTimeMillis();
        for (var a : manifests.agents()) if (now < a.expiresAt()) catalog.put(a.agentId(), a.digest());
        return catalog;
    }

    byte[] issue(
            TaskHistory h,
            String purpose,
            String agent,
            String text,
            String requestDigest,
            String declaration,
            JsonNode target,
            String fixture,
            UUID auth) {
        return sign(
                journal.keys(),
                "mandate",
                obj(
                        kv("protocolVersion", 60),
                        kv("taskId", h.task),
                        kv("purpose", purpose),
                        kv("audience", agent),
                        kv("mandateId", UUID.randomUUID()),
                        kv("authorizationId", auth),
                        kv("authorizationVersion", auth == null ? null : h.version),
                        kv("requestText", text),
                        kv("requestDigest", requestDigest),
                        kv("declarationDigest", declaration),
                        kv("target", target),
                        kv("fixture", fixture),
                        kv("expiresAt", System.currentTimeMillis() + 60000)));
    }

    public JsonNode confirm(UUID task, String owner, JsonNode input) {
        return tx.execute(_ -> {
            var h = journal.load(task, owner, true);
            var d = h.declaration;
            keys(input, "version declarationDigest fixture");
            String fixture = input.path("fixture").asString("");
            require(fixture.length() <= 64
                    && (!input.has("fixture") || input.get("fixture").isString()));
            guard(
                    d != null
                            && d.event().eventNo() > h.request.event().eventNo()
                            && num(input, "version") == num(d.body(), "version")
                            && str(input, "declarationDigest").equals(sha256(d.raw())),
                    409,
                    "STALE");
            if (h.authorization != null && sha256(d.raw()).equals(str(h.authorization.meta(), "declarationDigest"))) {
                guard(!h.revoked() && fixture.equals(str(h.authorization.reply(), "fixture")), 409, "CONFLICT");
                return permit(h, h.authorization);
            }
            guard(h.revoked() || d.meta().get("expands").asBoolean(), 409, "ALREADY_AUTHORIZED");
            var catalog = live();
            guard(
                    catalog.containsKey(orchestrator)
                            && str(h.request.meta(), "entryContract").equals(catalog.get(d.agent())),
                    403,
                    "CONTRACT_CHANGED");
            var g = d.body().get("requestedGrant");
            var scope = Scope.read(
                    g,
                    catalog.values().stream()
                            .map(journal.registry().approved::get)
                            .toList());
            if (h.authorization != null
                    && h.current().stream().noneMatch(s -> s.type().equals("REVOKE"))) revoke(h);
            h.version++;
            var auth = UUID.randomUUID();
            var expires = System.currentTimeMillis() + 3600000;
            new AuthorizationRepository(journal.db()).save(h, catalog, scope, auth, expires);
            var meta = obj(
                    kv("authorizationId", auth),
                    kv("expiresAt", expires),
                    kv("grant", g),
                    kv("declarationDigest", sha256(d.raw())),
                    kv("catalogDigest", digest(JSON.valueToTree(catalog))));
            var target = obj(kv("facts", d.body().get("facts")), kv("actions", scope.actions()));
            return permit(
                    h,
                    h.append(
                            "AUTHORIZE",
                            "USER",
                            "AUTHORIZE",
                            d.id(),
                            auth,
                            meta,
                            obj(),
                            null,
                            e -> issue(
                                    h,
                                    "RUN",
                                    orchestrator,
                                    null,
                                    str(d.body(), "requestDigest"),
                                    sha256(d.raw()),
                                    target,
                                    fixture,
                                    auth)));
        });
    }

    void revoke(TaskHistory h) {
        journal.keys().requireSigner();
        journal.db()
                .sql("update authorizations set revoked_at=clock_timestamp() where task_id=:t and version=:v")
                .param("t", h.task)
                .param("v", h.version)
                .update();
        h.append("REVOKE", "USER", "REVOKE", h.authorization.id(), UUID.randomUUID(), obj(), obj(), null, null);
    }

    public void cancel(UUID task, String owner, int version) {
        tx.executeWithoutResult(_ -> {
            var h = journal.load(task, owner, true);
            guard(!h.revoked() && version == h.version, 409, "REVOKED");
            revoke(h);
        });
    }

    public JsonNode again(UUID request, String owner, JsonNode input) {
        return tx.execute(_ -> {
            keys(input, "requestHash");
            var h = journal.load(journal.taskForEvent(request), owner, true);
            var s = h.byId.get(request);
            guard(
                    s.type().equals("EXEC_REQ")
                            && s.version(h.version)
                            && s.eventHash().equals(str(input, "requestHash"))
                            && !h.revoked(),
                    409,
                    "STALE");
            guard(h.execution(request) == null, 409, "EXECUTED");
            var parameters = FieldProvenance.visibleParameters(h, s);
            if (h.run.type().equals("RECONFIRM")
                    && request.equals(h.run.event().parentEventId())
                    && num(h.run.reply(), "expiresAt") > System.currentTimeMillis()) {
                // A historical envelope cannot be redacted or re-signed for replay.
                guard(fields(h.run.reply().path("target").path("parameters")).equals(parameters), 409, "STALE");
                return permit(h, h.run);
            }
            guard(Evaluation.assess(h, s, null).value().equals("NEEDS_APPROVAL"), 409, "NOT_ELIGIBLE");
            var permit = h.authorization.reply();
            var target = obj(
                    kv("requestId", request),
                    kv("requestHash", s.eventHash()),
                    kv("parameters", parameters),
                    kv("action", s.action()),
                    kv("facts", permit.get("target").get("facts")),
                    kv("actions", h.scope.actions()));
            return permit(
                    h,
                    h.append(
                            "RECONFIRM",
                            "USER",
                            "RECONFIRM",
                            request,
                            UUID.randomUUID(),
                            obj(kv("requestHash", s.eventHash())),
                            obj(),
                            null,
                            e -> issue(
                                    h,
                                    "RECONFIRM",
                                    orchestrator,
                                    null,
                                    str(permit, "requestDigest"),
                                    str(permit, "declarationDigest"),
                                    target,
                                    str(permit, "fixture"),
                                    id(permit, "authorizationId"))));
        });
    }
}
