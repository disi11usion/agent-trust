package com.agenttrust.authorization;

import com.agenttrust.task.Task;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Domain-neutral store of confirmed intents and authorization versions. The task row names the domain. */
@Repository
public class AuthorizationRepository {
    private static final TypeReference<Map<String, String>> LIMITS = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public AuthorizationRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void appendIntent(UUID task, int version, Intent intent) {
        int inserted = jdbc.sql("""
                INSERT INTO user_intents(task_id,domain_id,version,intent_type,limits)
                SELECT id,domain_id,:version,:type,CAST(:limits AS jsonb) FROM tasks WHERE id=:task
                """)
                .param("task", task)
                .param("version", version)
                .param("type", intent.type())
                .param("limits", json.writeValueAsString(intent.limits()))
                .update();
        if (inserted != 1) throw new IllegalStateException("Unknown task");
    }

    public boolean matchesIntent(UUID task, int version, Intent intent) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM user_intents WHERE task_id=:task AND version=:version
                    AND intent_type=:type AND limits=CAST(:limits AS jsonb))
                """)
                .param("task", task)
                .param("version", version)
                .param("type", intent.type())
                .param("limits", json.writeValueAsString(intent.limits()))
                .query(Boolean.class)
                .single();
    }

    public Grant authorize(Task task, int version, Intent intent) {
        jdbc.sql("""
                INSERT INTO authorizations(task_id,user_id,domain_id,version,intent_version,allowed_actions,
                                           limits,confirmed_at,expires_at)
                SELECT :task,:user,:domain,:version,:version,string_to_array(:actions,','),CAST(:limits AS jsonb),
                       confirmed,confirmed+interval '1 hour' FROM (SELECT clock_timestamp() AS confirmed) t
                """)
                .param("task", task.id())
                .param("user", task.userId())
                .param("domain", task.domainId())
                .param("version", version)
                .param("actions", String.join(",", intent.actions()))
                .param("limits", json.writeValueAsString(intent.limits()))
                .update();
        return grant(task.id(), version);
    }

    public Grant grant(UUID task, int version) {
        return jdbc.sql("""
                SELECT id,task_id,user_id,version,intent_version,array_to_string(allowed_actions,',') AS actions,
                       limits::text AS limits,max_executions,confirmed_at,expires_at,revoked_at
                FROM authorizations WHERE task_id=:task AND version=:version
                """)
                .param("task", task)
                .param("version", version)
                .query(this::grant)
                .single();
    }

    private Grant grant(ResultSet row, int number) throws SQLException {
        return new Grant(
                row.getObject("id", UUID.class),
                row.getObject("task_id", UUID.class),
                row.getString("user_id"),
                row.getInt("version"),
                row.getInt("intent_version"),
                row.getString("actions"),
                Map.copyOf(json.readValue(row.getString("limits"), LIMITS)),
                row.getInt("max_executions"),
                row.getTimestamp("confirmed_at").toInstant(),
                row.getTimestamp("expires_at").toInstant(),
                Optional.ofNullable(row.getTimestamp("revoked_at"))
                        .map(java.sql.Timestamp::toInstant)
                        .orElse(null));
    }

    public boolean active(UUID task, int version) {
        return jdbc.sql("""
                SELECT revoked_at IS NULL AND expires_at>clock_timestamp() AND version=:version
                FROM authorizations WHERE task_id=:task ORDER BY version DESC LIMIT 1
                """)
                .param("task", task)
                .param("version", version)
                .query(Boolean.class)
                .single();
    }

    public boolean live(UUID task, int version) {
        // Evaluate expiry only after acquiring the authorization lock.
        int latest = jdbc.sql("""
                SELECT version FROM authorizations WHERE task_id=:task ORDER BY version DESC LIMIT 1 FOR UPDATE
                """).param("task", task).query(Integer.class).single();
        return latest == version && active(task, version);
    }

    public boolean revoke(UUID task, int version) {
        return jdbc.sql("""
                UPDATE authorizations SET revoked_at=clock_timestamp() WHERE task_id=:task AND version=:version AND revoked_at IS NULL
                """).param("task", task).param("version", version).update() == 1;
    }
}
