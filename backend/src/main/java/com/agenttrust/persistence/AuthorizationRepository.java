package com.agenttrust.persistence;

import static com.agenttrust.contract.Contract.JSON;
import static com.agenttrust.protocol.Wire.PROFILE;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AuthorizationRepository {
    private final JdbcClient db;

    AuthorizationRepository(JdbcClient db) {
        this.db = db;
    }

    public record ContractRow(
            UUID taskId,
            int authorizationVersion,
            String agentId,
            String digest,
            byte[] contract,
            byte[] firstBody,
            byte[] frozenManifest) {}

    public record GrantRow(
            UUID taskId,
            UUID id,
            int version,
            String userId,
            int intentVersion,
            List<String> actions,
            boolean revoked,
            String limits,
            long expiry,
            String declaration) {}

    public List<ContractRow> contracts(Collection<UUID> tasks) {
        return db.sql(Sql.load("authorization/contracts"))
                .param("tasks", tasks)
                .query(ContractRow.class)
                .list();
    }

    public List<GrantRow> grants(Collection<UUID> tasks) {
        return db.sql(Sql.load("authorization/grants"))
                .param("tasks", tasks)
                .query((rs, i) -> new GrantRow(
                        rs.getObject("task_id", UUID.class),
                        rs.getObject("id", UUID.class),
                        rs.getInt("version"),
                        rs.getString("user_id"),
                        rs.getInt("intent_version"),
                        Arrays.asList((String[]) rs.getArray("allowed_actions").getArray()),
                        rs.getBoolean("revoked"),
                        rs.getString("limits"),
                        rs.getLong("expiry"),
                        rs.getString("declaration")))
                .list();
    }

    public record Grant(
            UUID id,
            UUID task,
            String owner,
            int version,
            int revision,
            String digest,
            List<String> actions,
            long expires,
            String grant) {}

    public void save(Grant grant, Map<String, String> catalog, Map<String, String> originals) {
        if (!catalog.keySet().equals(originals.keySet())) throw new IllegalArgumentException();
        db.sql(Sql.load("authorization/intent"))
                .param("task", grant.task())
                .param("revision", grant.revision())
                .param("profile", PROFILE)
                .param("digest", grant.digest())
                .update();
        db.sql(Sql.load("authorization/grant"))
                .param("id", grant.id())
                .param("task", grant.task())
                .param("owner", grant.owner())
                .param("version", grant.version())
                .param("revision", grant.revision())
                .param("expires", grant.expires())
                .param("grant", grant.grant())
                .param("actions", String.join(",", grant.actions()))
                .param("profile", PROFILE)
                .update();
        db.sql(Sql.load("authorization/catalog"))
                .param("task", grant.task())
                .param("version", grant.version())
                .param("catalog", JSON.writeValueAsString(catalog))
                .param("proofs", JSON.writeValueAsString(originals))
                .update();
        db.sql("UPDATE tasks SET status='AUTHORIZED' WHERE id=:id")
                .param("id", grant.task())
                .update();
    }

    public void revoke(UUID task, int version) {
        db.sql("UPDATE authorizations SET revoked_at=clock_timestamp() WHERE task_id=:task AND version=:version")
                .param("task", task)
                .param("version", version)
                .update();
    }
}
