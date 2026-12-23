package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;

import com.agenttrust.contract.*;
import com.agenttrust.remote.Event60.Stored;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@Component
record Mandates60(
        Journal60 journal,
        Manifests manifests,
        TransactionTemplate tx,
        @Value("${agenttrust.entry-agent}") String entry,
        @Value("${agenttrust.orchestrator-agent}") String orchestrator) {
    JsonNode permit(History60 h, Stored s) {
        return obj("taskId", h.task, "mandate", encode(s.response()), "purpose", str(s.reply(), "purpose"));
    }

    Map<String, String> live() {
        var catalog = new TreeMap<String, String>();
        long now = System.currentTimeMillis();
        for (var a : manifests.agents()) if (now < a.expiresAt()) catalog.put(a.agentId(), a.digest());
        return catalog;
    }

    byte[] issue(
            History60 h,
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
                        "protocolVersion",
                        60,
                        "taskId",
                        h.task,
                        "purpose",
                        purpose,
                        "audience",
                        agent,
                        "mandateId",
                        UUID.randomUUID(),
                        "authorizationId",
                        auth,
                        "authorizationVersion",
                        auth == null ? null : h.version,
                        "requestText",
                        text,
                        "requestDigest",
                        requestDigest,
                        "declarationDigest",
                        declaration,
                        "target",
                        target,
                        "fixture",
                        fixture,
                        "expiresAt",
                        System.currentTimeMillis() + 60000));
    }

    public JsonNode request(UUID task, String owner, JsonNode input, boolean renew) {
        return tx.execute(_ -> {
            journal.keys().requireSigner();
            keys(input, task == null ? "originalRequest entryAgent" : renew ? "" : "originalRequest");
            var h = task == null ? new History60(journal, UUID.randomUUID(), owner) : journal.load(task, owner, true);
            if (renew)
                guard(
                        (h.declaration == null
                                        || h.declaration.event().eventNo()
                                                < h.request.event().eventNo())
                                && num(h.request.reply(), "expiresAt") <= System.currentTimeMillis(),
                        409,
                        "ACTIVE");
            String text = renew ? str(h.request.meta(), "originalRequest") : str(input, "originalRequest");
            require(!text.isBlank() && text.codePointCount(0, text.length()) <= 2000);
            String actor = task == null
                    ? input.path("entryAgent").asString(entry)
                    : str(h.root().meta(), "entryAgent");
            var digest = live().get(actor);
            guard(
                    digest != null
                            && journal.registry().approved.get(digest).actions().values().stream()
                                    .anyMatch(a -> a.kind().equals("declare")),
                    403,
                    "UNKNOWN_AGENT");
            if (task == null)
                journal.db()
                        .sql(
                                "insert into tasks(id,user_id,original_request,status,domain_id) values(:t,:o,:r,'PENDING_CONFIRMATION',:d)")
                        .param("t", h.task)
                        .param("o", owner)
                        .param("r", text)
                        .param("d", PROFILE)
                        .update();
            String prior = h.declaration == null ? null : sha256(h.declaration.raw());
            var target = obj(
                    "version",
                    h.declaration == null ? 1 : num(h.declaration.body(), "version") + 1,
                    "supersedes",
                    prior);
            String type = task == null ? "ROOT" : "REQUEST";
            var meta = obj(
                    "originalRequest",
                    text,
                    "requestDigest",
                    hash(text),
                    "owner",
                    owner,
                    "entryAgent",
                    actor,
                    "entryContract",
                    digest,
                    "protocolVersion",
                    60,
                    "renewal",
                    renew);
            return permit(
                    h,
                    h.append(
                            type,
                            "USER",
                            type,
                            task == null ? null : h.all.getLast().id(),
                            UUID.randomUUID(),
                            meta,
                            obj(),
                            null,
                            e -> issue(h, "DECLARE", actor, text, hash(text), prior, target, null, null)));
        });
    }

    byte[] declare(History60 h, Signed signed) {
        var n = signed.data();
        keys(n, "taskId mandateId version supersedes reason requestDigest goal plan facts keyFields requestedGrant");
        var p = h.request.reply();
        guard(
                signed.actor().equals(str(p, "audience")) && id(n, "mandateId").equals(id(p, "mandateId")),
                403,
                "IDENTITY");
        guard(
                num(p, "expiresAt") > System.currentTimeMillis()
                        && str(p, "requestDigest").equals(str(n, "requestDigest")),
                403,
                "EXPIRED");
        int v = Math.toIntExact(num(n, "version"));
        require(v == (h.declaration == null ? 1 : num(h.declaration.body(), "version") + 1));
        require(
                v == 1
                        ? n.path("supersedes").isNull()
                        : sha256(h.declaration.raw()).equals(str(n, "supersedes"))
                                && !str(n, "reason").isBlank());
        require(str(n, "goal").length() <= 500
                && strings(n.path("plan"), "[A-Za-z][A-Za-z0-9_-]{0,63}").size() <= 32);
        var facts = fields(n.path("facts"));
        require(facts.size() <= 16 && facts.values().stream().allMatch(x -> x.length() <= 256));
        var refs = strings(n.path("keyFields"), ".+");
        require(refs.size() <= 16);
        var catalog = journal.registry().approved.values();
        for (var ref : refs) Scope.field(catalog, ref, false);
        var next = Scope.read(n.path("requestedGrant"), catalog);
        var meta = obj("version", v, "kind", "task-declaration", "expands", h.scope == null || next.expands(h.scope));
        return h.append(
                        "DECLARE",
                        signed.actor(),
                        "DECLARE",
                        h.request.id(),
                        id(p, "mandateId"),
                        meta,
                        obj(),
                        signed,
                        null)
                .response();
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
            guard(d.meta().get("expands").asBoolean(), 409, "ALREADY_AUTHORIZED");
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
                    && !h.current().stream().anyMatch(s -> s.type().equals("REVOKE"))) revoke(h);
            h.version++;
            var auth = UUID.randomUUID();
            var expires = System.currentTimeMillis() + 3600000;
            new Grants60(journal.db()).save(h, catalog, scope, auth, expires);
            var meta = obj(
                    "authorizationId",
                    auth,
                    "expiresAt",
                    expires,
                    "grant",
                    g,
                    "declarationDigest",
                    sha256(d.raw()),
                    "catalogDigest",
                    digest(JSON.valueToTree(catalog)));
            var target = obj("facts", d.body().get("facts"), "actions", scope.actions());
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

    void revoke(History60 h) {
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
            var h = journal.load(new Grants60(journal.db()).task(request), owner, true);
            var s = h.byId.get(request);
            guard(
                    s.type().equals("EXEC_REQ")
                            && s.version(h.version)
                            && s.eventHash().equals(str(input, "requestHash"))
                            && !h.revoked(),
                    409,
                    "STALE");
            if (h.run.type().equals("RECONFIRM")
                    && request.equals(h.run.event().parentEventId())
                    && num(h.run.reply(), "expiresAt") > System.currentTimeMillis()) return permit(h, h.run);
            guard(Evaluation.assess(h, s, null, false).value().equals("NEEDS_APPROVAL"), 409, "NOT_ELIGIBLE");
            var permit = h.authorization.reply();
            var target = obj(
                    "requestId",
                    request,
                    "requestHash",
                    s.eventHash(),
                    "parameters",
                    s.content(),
                    "action",
                    s.action(),
                    "facts",
                    permit.get("target").get("facts"),
                    "actions",
                    h.scope.actions());
            return permit(
                    h,
                    h.append(
                            "RECONFIRM",
                            "USER",
                            "RECONFIRM",
                            request,
                            UUID.randomUUID(),
                            obj("requestHash", s.eventHash()),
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
