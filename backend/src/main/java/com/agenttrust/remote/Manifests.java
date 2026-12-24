package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Registry.*;

import com.agenttrust.contract.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

@RestController
record Manifests(Registry registry, JdbcClient db, TransactionTemplate tx) {
    record Agent(
            String agentId,
            String digest,
            long issuedAt,
            long expiresAt,
            String softwareVersion,
            String displayName,
            String description,
            String reporter,
            Map<String, Action> actions) {}

    Agent decode(byte[] raw) {
        var signed = registry.open("agent-manifest", raw);
        var n = signed.data();
        keys(
                n,
                "manifestVersion agentId protocolVersions contract issuedAt expiresAt softwareVersion displayName description");
        guard(signed.actor().equals(n.path("agentId").asString("")), 403, "IDENTITY");
        require(n.path("manifestVersion").isInt() && n.get("manifestVersion").asInt() == 1);
        var versions = n.path("protocolVersions");
        require(versions.isArray()
                && versions.valueStream().allMatch(JsonNode::isInt)
                && versions.valueStream().anyMatch(v -> v.asInt() == 60));
        for (var key : List.of("issuedAt", "expiresAt"))
            require(n.path(key).isIntegralNumber() && n.get(key).canConvertToLong());
        for (var key : List.of("softwareVersion", "displayName", "description"))
            if (n.has(key))
                require(n.get(key).isString() && valid("text", n.get(key).asString()));
        long start = n.get("issuedAt").asLong(), end = n.get("expiresAt").asLong();
        require(start > 0 && end > start && end - start <= 600000);
        var bytes = Base64.getDecoder().decode(n.get("contract").asString());
        var c = Contract.parse(bytes);
        require(c.agentId().equals(signed.actor()));
        var digest = sha256(bytes);
        guard(registry.approved.containsKey(digest), 403, "CONTRACT_NOT_APPROVED");
        return new Agent(
                c.agentId(),
                digest,
                start,
                end,
                n.path("softwareVersion").asString(null),
                n.path("displayName").asString(null),
                n.path("description").asString(null),
                c.reporter(),
                c.actions());
    }

    AgentProtocol.Response reject(String kind, byte[] raw, int status, String reason) {
        db.sql("insert into evidence_rejections(kind,raw_body,reason) values (:k,:raw,:r)")
                .param("k", kind)
                .param("raw", Arrays.copyOf(raw, Math.min(32768, raw.length)))
                .param("r", reason)
                .update();
        return new AgentProtocol.Response(status, JSON.writeValueAsBytes(Map.of("reason", reason)));
    }

    AgentProtocol.Response receive(byte[] raw) {
        try {
            var agent = decode(raw);
            tx.executeWithoutResult(_ -> save(agent, raw));
            return new AgentProtocol.Response(200, JSON.writeValueAsBytes(Map.of("digest", agent.digest)));
        } catch (Denied d) {
            return reject("agent-manifest", raw, d.status, d.getMessage());
        } catch (IllegalArgumentException | NullPointerException | JacksonException bad) {
            return reject("agent-manifest", raw, 400, "CONTRACT_VIOLATION");
        }
    }

    void save(Agent a, byte[] raw) {
        db.sql("select pg_advisory_xact_lock(hashtextextended(:name,60))")
                .param("name", a.agentId)
                .query((rs, i) -> true)
                .single();
        record Prior(byte[] raw, long issuedAt) {}
        // Compare the stored time, so that a rotated key can still replace the old manifest.
        var old = db.sql("""
 select raw_body,(extract(epoch from issued_at)*1000)::bigint as issued from agent_manifests where agent_id=:id
 """)
                .param("id", a.agentId)
                .query((rs, i) -> new Prior(rs.getBytes("raw_body"), rs.getLong("issued")))
                .optional();
        if (old.isPresent() && Arrays.equals(old.get().raw(), raw)) return;
        long now = System.currentTimeMillis();
        guard(a.issuedAt <= now && now < a.expiresAt, 403, "MANIFEST_EXPIRED");
        guard(old.isEmpty() || a.issuedAt > old.get().issuedAt(), 409, "REPLAY");
        var contract =
                registry.open("agent-manifest", raw).data().get("contract").asString();
        // The stored proof of registration follows a rotated key, or new grants could not be verified.
        var proof = db.sql("select first_body from agent_contracts where digest=:d")
                .param("d", a.digest)
                .query(byte[].class)
                .optional();
        if (proof.isPresent() && !registry.signed(proof.get()))
            db.sql("update agent_contracts set first_body=:raw where digest=:d")
                    .param("raw", raw)
                    .param("d", a.digest)
                    .update();
        db.sql(
                        "insert into agent_contracts(digest,agent_id,contract,first_body) values(:d,:id,decode(:c,'base64'),:raw) on conflict do nothing")
                .param("d", a.digest)
                .param("id", a.agentId)
                .param("c", contract)
                .param("raw", raw)
                .update();
        db.sql("""
 insert into agent_manifests(agent_id,digest,raw_body,issued_at,expires_at)
 values(:id,:d,:raw,to_timestamp(:s/1000.0),to_timestamp(:e/1000.0))
 on conflict (agent_id) do update set digest=excluded.digest,raw_body=excluded.raw_body,issued_at=excluded.issued_at,expires_at=excluded.expires_at
 """)
                .param("id", a.agentId)
                .param("d", a.digest)
                .param("raw", raw)
                .param("s", a.issuedAt)
                .param("e", a.expiresAt)
                .update();
    }

    @GetMapping("/api/agents")
    public List<Agent> agents() {
        return db
                .sql("""
 select m.agent_id,m.digest,m.raw_body,c.contract,c.first_body from agent_manifests m join agent_contracts c using(agent_id,digest) order by m.agent_id
 """)
                .query((rs, i) -> {
                    String digest = rs.getString(2);
                    if (!registry.approved.containsKey(digest)
                            || !registry.signed(rs.getBytes(3))
                            || !registry.signed(rs.getBytes(5))) return null;
                    var a = decode(rs.getBytes(3));
                    require(a.agentId.equals(rs.getString(1))
                            && digest.equals(a.digest)
                            && digest.equals(sha256(rs.getBytes(4)))
                            && decode(rs.getBytes(5)).digest.equals(digest));
                    return a;
                })
                .list()
                .stream()
                .filter(Objects::nonNull)
                .toList();
    }
}
