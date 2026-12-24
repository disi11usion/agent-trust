package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Wire.*;

import com.agenttrust.contract.*;
import java.util.*;

/** Checks the tables beside the event chain against the signed events that produced them. */
record EvidenceAudit(TaskHistory h) {
    void verify() {
        contracts();
        salts();
        grants();
        for (var s : h.all)
            if (s.body() != null && s.type().matches("RETURN|EXEC_REQ|FAILURE|EXEC_RESULT"))
                h.inspections.put(s.id(), CallResults.verify(h, s));
        h.bindings.verify(h);
    }

    private void contracts() {
        h.store
                .db()
                .sql("""
 select t.authorization_version,t.agent_id,t.digest,c.contract,c.first_body from task_contracts t
 join agent_contracts c using(agent_id,digest) where t.task_id=:id
 """)
                .param("id", h.task)
                .query((rs, i) -> {
                    var agent = rs.getString(2);
                    var digest = rs.getString(3);
                    require(digest.equals(sha256(rs.getBytes(4)))
                            && h.store.registry().approved.get(digest).agentId().equals(agent));
                    var initial = h.store.registry().open("agent-manifest", rs.getBytes(5));
                    require(agent.equals(initial.actor())
                            && sha256(decode(str(initial.data(), "contract"))).equals(digest));
                    h.catalogs
                            .computeIfAbsent(rs.getInt(1), _ -> new TreeMap<>())
                            .put(agent, digest);
                    return true;
                })
                .list();
    }

    private void salts() {
        h.store
                .db()
                .sql("select event_id,field,salt from evidence_salts where task_id=:t")
                .param("t", h.task)
                .query((rs, i) -> h.salts
                        .computeIfAbsent(rs.getObject(1, UUID.class), _ -> new TreeMap<>())
                        .put(rs.getString(2), rs.getBytes(3)))
                .list();
    }

    private void grants() {
        var grants = h.all.stream().filter(s -> s.type().equals("AUTHORIZE")).toList();
        var checked = h.store
                .db()
                .sql("""
 select a.*, (extract(epoch from expires_at)*1000)::bigint as expiry,i.limits->>'digest' as declaration
 from authorizations a join user_intents i on i.task_id=a.task_id and i.version=a.intent_version
 where a.task_id=:id order by a.version
 """)
                .param("id", h.task)
                .query((rs, i) -> {
                    var grant = grants.get(i);
                    var v = i + 1;
                    var meta = grant.meta();
                    var g = meta.get("grant");
                    var catalog = h.catalogs.get(v);
                    require(v == rs.getInt("version")
                            && grant.version(v)
                            && rs.getObject("id", UUID.class).equals(id(meta, "authorizationId"))
                            && rs.getLong("expiry") == num(meta, "expiresAt")
                            && h.owner.equals(rs.getString("user_id")));
                    var declaration = h.byId.get(grant.event().parentEventId());
                    require(declaration.type().equals("DECLARE")
                            && sha256(declaration.raw()).equals(rs.getString("declaration"))
                            && num(declaration.body(), "version") == rs.getInt("intent_version")
                            && canonical(declaration.body().get("requestedGrant"))
                                    .equals(canonical(g)));
                    require(str(meta, "declarationDigest").equals(rs.getString("declaration"))
                            && digest(JSON.valueToTree(catalog)).equals(str(meta, "catalogDigest")));
                    require(canonical(g).equals(str(JSON.readTree(rs.getString("limits")), "grant")));
                    h.scope = Scope.read(
                            g,
                            catalog.values().stream()
                                    .map(h.store.registry().approved::get)
                                    .toList());
                    require(h.scope.actions().equals(Arrays.asList((String[])
                            rs.getArray("allowed_actions").getArray())));
                    require((rs.getObject("revoked_at") != null)
                            == h.all.stream()
                                    .anyMatch(e -> e.version(v) && e.type().equals("REVOKE")));
                    return true;
                })
                .list();
        require(checked.size() == grants.size() && h.catalogs.size() == grants.size());
    }
}
