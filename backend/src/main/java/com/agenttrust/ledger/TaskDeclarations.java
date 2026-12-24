package com.agenttrust.ledger;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Registry.*;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.contract.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@Service
public record TaskDeclarations(MandateService mandates, TransactionTemplate tx) {
    public JsonNode request(UUID task, String owner, JsonNode input, boolean renew) {
        return tx.execute(_ -> {
            mandates.journal().keys().requireSigner();
            keys(input, task == null ? "originalRequest entryAgent" : renew ? "" : "originalRequest");
            var h = task == null
                    ? new TaskHistory(mandates.journal(), UUID.randomUUID(), owner)
                    : mandates.journal().load(task, owner, true);
            require(!input.has("entryAgent") || input.get("entryAgent").isString());
            return request(h, task == null, input, renew);
        });
    }

    JsonNode request(TaskHistory h, boolean create, JsonNode input, boolean renew) {
        mandates.journal().keys().requireSigner();
        var owner = h.owner;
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
        String actor = create
                ? input.path("entryAgent").asString(mandates.entry())
                : str(h.root().meta(), "entryAgent");
        var digest = mandates.manifests().live().get(actor);
        guard(
                digest != null
                        && mandates.journal().registry().approved().get(digest).actions().values().stream()
                                .anyMatch(a -> a.kind().equals("declare")),
                403,
                "UNKNOWN_AGENT");
        if (create) mandates.journal().tasks().create(h.task, owner, text);
        String prior = h.declaration == null ? null : sha256(h.declaration.raw());
        var target = obj(
                kv("version", h.declaration == null ? 1 : num(h.declaration.body(), "version") + 1),
                kv("supersedes", prior));
        String type = create ? "ROOT" : "REQUEST";
        var meta = obj(
                kv("originalRequest", text),
                kv("requestDigest", hash(text)),
                kv("owner", owner),
                kv("entryAgent", actor),
                kv("entryContract", digest),
                kv("protocolVersion", 60),
                kv("renewal", renew));
        return mandates.permit(
                h,
                h.append(
                        type,
                        "USER",
                        type,
                        create ? null : h.all.getLast().id(),
                        UUID.randomUUID(),
                        meta,
                        obj(),
                        null,
                        e -> mandates.issue(h, "DECLARE", actor, text, hash(text), prior, target, null, null)));
    }

    byte[] declare(TaskHistory h, Signed signed) {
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
        guard(
                str(h.request.meta(), "entryContract")
                        .equals(mandates.manifests().live().get(signed.actor())),
                403,
                "CONTRACT_CHANGED");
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
        var catalog = mandates.journal().registry().approved().values();
        for (var ref : refs) Scope.field(catalog, ref, false);
        var next = Scope.read(n.path("requestedGrant"), catalog);
        var meta = obj(
                kv("version", v), kv("kind", "task-declaration"), kv("expands", h.revoked() || next.expands(h.scope)));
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
}
