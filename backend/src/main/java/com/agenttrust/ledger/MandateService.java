package com.agenttrust.ledger;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Registry.*;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.contract.*;
import com.agenttrust.directory.ManifestService;
import com.agenttrust.persistence.AuthorizationRepository.Grant;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@Service
public record MandateService(
        EvidenceJournal journal,
        ManifestService manifests,
        TransactionTemplate tx,
        @Value("${agenttrust.entry-agent}") String entry,
        @Value("${agenttrust.orchestrator-agent}") String orchestrator) {
    JsonNode permit(TaskHistory h, Stored s) {
        return obj(kv("taskId", h.task), kv("mandate", encode(s.response())), kv("purpose", str(s.reply(), "purpose")));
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
            keys(input, "version declarationDigest fixture");
            return confirm(h, input, orchestrator);
        });
    }

    JsonNode confirm(TaskHistory h, JsonNode input, String orchestrator) {
        var d = h.declaration;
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
            guard(
                    !h.revoked()
                            && orchestrator.equals(str(h.authorization.reply(), "audience"))
                            && fixture.equals(str(h.authorization.reply(), "fixture")),
                    409,
                    "CONFLICT");
            return permit(h, h.authorization);
        }
        guard(h.revoked() || d.meta().get("expands").asBoolean(), 409, "ALREADY_AUTHORIZED");
        var catalog = manifests.live();
        guard(
                catalog.containsKey(orchestrator)
                        && str(h.request.meta(), "entryContract").equals(catalog.get(d.agent())),
                403,
                "CONTRACT_CHANGED");
        var g = d.body().get("requestedGrant");
        var scope = Scope.read(
                g,
                catalog.values().stream()
                        .map(journal.registry().approved()::get)
                        .toList());
        if (h.authorization != null
                && h.current().stream().noneMatch(s -> s.type().equals("REVOKE"))) revoke(h);
        h.version++;
        var auth = UUID.randomUUID();
        var expires = System.currentTimeMillis() + 3600000;
        var grant = new Grant(
                auth,
                h.task,
                h.owner,
                h.version,
                Math.toIntExact(num(d.body(), "version")),
                sha256(d.raw()),
                scope.actions(),
                expires,
                canonical(g));
        journal.grants().save(grant, catalog);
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
    }

    void revoke(TaskHistory h) {
        journal.keys().requireSigner();
        journal.grants().revoke(h.task, h.version);
        h.append("REVOKE", "USER", "REVOKE", h.authorization.id(), UUID.randomUUID(), obj(), obj(), null, null);
    }

    public void cancel(UUID task, String owner, int version) {
        tx.executeWithoutResult(_ -> {
            var h = journal.load(task, owner, true);
            cancel(h, version);
        });
    }

    void cancel(TaskHistory h, int version) {
        guard(!h.revoked() && version == h.version, 409, "REVOKED");
        revoke(h);
    }

    public JsonNode again(UUID request, String owner, JsonNode input) {
        return tx.execute(_ -> {
            keys(input, "requestHash");
            var h = journal.load(journal.taskForEvent(request), owner, true);
            return again(h, request, input);
        });
    }

    JsonNode again(TaskHistory h, UUID request, JsonNode input) {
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
                                str(permit, "audience"),
                                null,
                                str(permit, "requestDigest"),
                                str(permit, "declarationDigest"),
                                target,
                                str(permit, "fixture"),
                                id(permit, "authorizationId"))));
    }
}
