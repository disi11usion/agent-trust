package com.agenttrust.ledger;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.contract.*;
import com.agenttrust.persistence.AuthorizationRepository.*;
import java.util.*;

/** Checks the tables beside the event chain against the signed events that produced them. */
record EvidenceAudit(TaskHistory h) {
    void verify(List<ContractRow> contracts, List<GrantRow> grants) {
        ClientAudit.verify(h);
        var signed = h.all.stream().filter(s -> s.type().equals("AUTHORIZE")).toList();
        var originals = new HashMap<Integer, Map<String, String>>();
        for (var row : contracts) {
            var grant = signed.get(row.authorizationVersion() - 1);
            EvidenceJournal.validate("ORIGINAL", grant.event(), () -> contract(row, grant, originals));
        }
        for (var grant : signed) {
            if (!grant.meta().has("manifestDigest")) continue;
            var bodies = originals.get(grant.event().authorizationVersion());
            if (bodies == null) throw new com.agenttrust.protocol.Registry.Denied("MISSING", grant.event());
            if (!digest(JSON.valueToTree(bodies)).equals(str(grant.meta(), "manifestDigest")))
                throw new com.agenttrust.protocol.Registry.Denied("ORIGINAL", grant.event());
        }
        grants(grants);
        for (var s : h.all)
            if (s.body() != null && s.type().matches("RETURN|EXEC_REQ|FAILURE|EXEC_RESULT"))
                EvidenceJournal.validate(
                        "ORIGINAL", s.event(), () -> h.inspections.put(s.id(), CallResults.verify(h, s)));
        Delegation.verify(h);
        InputEvidence.verify(h);
        h.bindings.verify(h);
    }

    private void contract(
            ContractRow row,
            com.agenttrust.protocol.EvidenceEvent.Stored grant,
            Map<Integer, Map<String, String>> originals) {
        var agent = row.agentId();
        var digest = row.digest();
        var contract = h.store.registry().frozenContract(digest, row.contract());
        h.frozen.put(digest, contract);
        require(contract.agentId().equals(agent));
        var raw = row.firstBody();
        if (grant.meta().has("manifestDigest")) {
            raw = row.frozenManifest();
            if (raw == null) throw new com.agenttrust.protocol.Registry.Denied("MISSING", grant.event());
            originals
                    .computeIfAbsent(row.authorizationVersion(), _ -> new TreeMap<>())
                    .put(agent, encode(raw));
        } else require(row.frozenManifest() == null);
        var initial = h.store
                .registry()
                .historical("agent-manifest", raw, grant.event().at());
        require(agent.equals(initial.actor())
                && sha256(decode(str(initial.data(), "contract"))).equals(digest));
        h.catalogs
                .computeIfAbsent(row.authorizationVersion(), _ -> new TreeMap<>())
                .put(agent, digest);
    }

    private void grants(List<GrantRow> rows) {
        var grants = h.all.stream().filter(s -> s.type().equals("AUTHORIZE")).toList();
        if (rows.size() < grants.size() || h.catalogs.size() < grants.size())
            throw new com.agenttrust.protocol.Registry.Denied("MISSING", null);
        require(rows.size() == grants.size() && h.catalogs.size() == grants.size());
        var revoked = new HashSet<Integer>();
        for (var event : h.all)
            if (event.type().equals("REVOKE")) revoked.add(event.event().authorizationVersion());
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            var grant = grants.get(i);
            var v = i + 1;
            var meta = grant.meta();
            var g = meta.get("grant");
            var catalog = h.catalogs.get(v);
            require(v == row.version()
                    && grant.version(v)
                    && row.id().equals(id(meta, "authorizationId"))
                    && row.expiry() == num(meta, "expiresAt")
                    && h.owner.equals(row.userId()));
            var declaration = h.byId.get(grant.event().parentEventId());
            require(declaration.type().equals("DECLARE")
                    && sha256(declaration.raw()).equals(row.declaration())
                    && num(declaration.body(), "version") == row.intentVersion()
                    && canonical(declaration.body().get("requestedGrant")).equals(canonical(g)));
            require(str(meta, "declarationDigest").equals(row.declaration())
                    && digest(JSON.valueToTree(catalog)).equals(str(meta, "catalogDigest")));
            require(canonical(g).equals(str(JSON.readTree(row.limits()), "grant")));
            var frozen = catalog.values().stream().map(h.frozen::get).toList();
            compatible(frozen);
            h.scope = Scope.read(g, frozen);
            require(h.scope.actions().equals(row.actions()));
            require(row.revoked() == revoked.contains(v));
        }
    }
}
