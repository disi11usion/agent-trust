package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;
import static java.nio.charset.StandardCharsets.UTF_8;

import com.agenttrust.contract.*;
import com.agenttrust.remote.Event60.Stored;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

final class History60 {
    final Journal60 store;
    final UUID task;
    final String owner;
    final List<Stored> all = new ArrayList<>();
    final Map<UUID, Stored> byId = new HashMap<>();
    final Map<Integer, Map<String, String>> catalogs = new TreeMap<>();
    final Map<UUID, Map<String, byte[]>> salts = new HashMap<>();
    Stored authorization, declaration, request, run;
    int version;
    Scope scope;

    History60(Journal60 store, UUID task, String owner) {
        this.store = store;
        this.task = task;
        this.owner = owner;
    }

    Stored root() {
        return all.getFirst();
    }

    String head() {
        return all.isEmpty() ? PROFILE : all.getLast().historyHash();
    }

    void add(Stored s) {
        all.add(s);
        byId.put(s.id(), s);
        switch (s.type()) {
            case "ROOT", "REQUEST" -> request = s;
            case "DECLARE" -> declaration = s;
            case "AUTHORIZE" -> {
                authorization = s;
                version = s.event().authorizationVersion();
                run = s;
            }
            case "RECONFIRM" -> run = s;
        }
    }

    List<Stored> current() {
        return all.stream().filter(s -> s.version(version)).toList();
    }

    Stored find(String type, UUID attempt) {
        return all.stream()
                .filter(s -> s.type().equals(type) && s.attempt().equals(attempt))
                .findFirst()
                .orElse(null);
    }

    Stored result(UUID attempt) {
        return all.stream()
                .filter(s -> s.attempt().equals(attempt) && s.type().matches("RETURN|EXEC_REQ|FAILURE|EXEC_RESULT"))
                .findFirst()
                .orElse(null);
    }

    boolean revoked() {
        return authorization == null
                || current().stream().anyMatch(s -> s.type().equals("REVOKE"))
                || num(authorization.meta(), "expiresAt") <= System.currentTimeMillis();
    }

    boolean ended() {
        return run != null && find("END", id(run.reply(), "mandateId")) != null;
    }

    Contract contract(int v, String agent) {
        return store.registry().approved.get(catalogs.get(v).get(agent));
    }

    Action action(Stored call) {
        return contract(call.event().authorizationVersion(), str(call.body(), "callee"))
                .actions()
                .get(call.action());
    }

    Stored append(
            String type,
            String actor,
            String action,
            UUID parent,
            UUID attempt,
            ObjectNode meta,
            JsonNode out,
            Signed signed,
            Function<Event60, byte[]> answer) {
        guard(all.size() < 256, 409, "CAPACITY");
        if (signed != null) meta.put("messageDigest", sha256(signed.raw()));
        var event = new Event60(
                UUID.randomUUID(),
                task,
                all.size() + 1,
                parent,
                attempt,
                version == 0 ? null : version,
                actor,
                type,
                action,
                meta.path("source").asString("SIGNED"),
                meta,
                out,
                System.currentTimeMillis());
        var response = answer == null ? "{}".getBytes(UTF_8) : answer.apply(event);
        var e = new Stored(
                event,
                event.hash(),
                Event60.head(head(), event.hash(), response),
                signed == null ? null : signed.raw(),
                response,
                signed == null ? null : signed.data(),
                replyKind(type).isEmpty() ? null : platform(store.keys(), replyKind(type), response));
        store.persist(this, e);
        return e;
    }

    void verify() {
        var db = store.db();
        db.sql("""
 select t.authorization_version,t.agent_id,t.digest,c.contract,c.first_body from task_contracts t
 join agent_contracts c using(agent_id,digest) where t.task_id=:id
 """)
                .param("id", task)
                .query((rs, i) -> {
                    var agent = rs.getString(2);
                    var digest = rs.getString(3);
                    require(digest.equals(sha256(rs.getBytes(4)))
                            && store.registry().approved.get(digest).agentId().equals(agent));
                    var initial = store.registry().open("agent-manifest", rs.getBytes(5));
                    require(agent.equals(initial.actor())
                            && sha256(decode(str(initial.data(), "contract"))).equals(digest));
                    catalogs.computeIfAbsent(rs.getInt(1), _ -> new TreeMap<>()).put(agent, digest);
                    return true;
                })
                .list();
        db.sql("select event_id,field,salt from evidence_salts where task_id=:t")
                .param("t", task)
                .query((rs, i) -> salts.computeIfAbsent(rs.getObject(1, UUID.class), _ -> new TreeMap<>())
                        .put(rs.getString(2), rs.getBytes(3)))
                .list();
        var grants = all.stream().filter(s -> s.type().equals("AUTHORIZE")).toList();
        var checked = db.sql("""
 select a.*, (extract(epoch from expires_at)*1000)::bigint as expiry,i.limits->>'digest' as declaration
 from authorizations a join user_intents i on i.task_id=a.task_id and i.version=a.intent_version
 where a.task_id=:id order by a.version
 """)
                .param("id", task)
                .query((rs, i) -> {
                    var grant = grants.get(i);
                    var v = i + 1;
                    var meta = grant.meta();
                    var g = meta.get("grant");
                    var catalog = catalogs.get(v);
                    require(v == rs.getInt("version")
                            && grant.version(v)
                            && rs.getObject("id", UUID.class).equals(id(meta, "authorizationId"))
                            && rs.getLong("expiry") == num(meta, "expiresAt")
                            && owner.equals(rs.getString("user_id")));
                    require(str(meta, "declarationDigest").equals(rs.getString("declaration"))
                            && digest(JSON.valueToTree(catalog)).equals(str(meta, "catalogDigest")));
                    require(canonical(g).equals(str(JSON.readTree(rs.getString("limits")), "grant")));
                    scope = Scope.read(
                            g,
                            catalog.values().stream()
                                    .map(store.registry().approved::get)
                                    .toList());
                    require(scope.actions().equals(Arrays.asList((String[])
                            rs.getArray("allowed_actions").getArray())));
                    require((rs.getObject("revoked_at") != null)
                            == all.stream()
                                    .anyMatch(e -> e.version(v) && e.type().equals("REVOKE")));
                    return true;
                })
                .list();
        require(checked.size() == grants.size() && catalogs.size() == grants.size());
        for (var s : all)
            if (s.body() != null && s.type().matches("RETURN|EXEC_REQ|FAILURE|EXEC_RESULT")) Results60.verify(this, s);
    }
}
