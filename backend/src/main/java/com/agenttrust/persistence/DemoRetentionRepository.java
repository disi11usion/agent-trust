package com.agenttrust.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("demo")
public class DemoRetentionRepository {
    private final JdbcClient jdbc;

    DemoRetentionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void requireDemoDatabase() {
        if (!jdbc.sql("""
                SELECT current_user = 'demo_app' AND current_database() IN ('agent_trust_demo','agent_trust_test')
                """).query(Boolean.class).single()) {
            throw new IllegalStateException("Demo retention requires a dedicated demo database and role");
        }
    }

    public List<UUID> expired() {
        return jdbc.sql(Sql.load("retention/expired")).query(UUID.class).list();
    }

    // FK order matters. Never truncate a surviving task's signed history.
    private static final List<String> DELETE_CHILDREN = List.of(
            "DELETE FROM client_messages WHERE task_id IN (:ids)",
            "DELETE FROM task_contracts WHERE task_id IN (:ids)",
            "DELETE FROM task_declarations WHERE task_id IN (:ids)",
            "DELETE FROM evidence_salts WHERE task_id IN (:ids)",
            "DELETE FROM evidence_messages WHERE task_id IN (:ids)",
            "DELETE FROM task_mandates WHERE task_id IN (:ids)",
            "DELETE FROM execution_events WHERE task_id IN (:ids)",
            "DELETE FROM delegations WHERE task_id IN (:ids)",
            "DELETE FROM authorizations WHERE task_id IN (:ids)",
            "DELETE FROM user_intents WHERE task_id IN (:ids)");

    public void remove(List<UUID> ids) {
        jdbc.sql("DELETE FROM evidence_rejections WHERE received_at < now() - interval '24 hours'")
                .update();
        if (ids.isEmpty()) return;
        for (var statement : DELETE_CHILDREN) {
            jdbc.sql(statement).param("ids", ids).update();
        }
        int deleted = jdbc.sql("DELETE FROM tasks WHERE id IN (:ids)")
                .param("ids", ids)
                .update();
        if (deleted != ids.size()) throw new IllegalStateException("Incomplete demo cleanup");
    }
}
