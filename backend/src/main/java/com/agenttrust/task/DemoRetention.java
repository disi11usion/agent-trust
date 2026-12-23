package com.agenttrust.task;

import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("demo")
class DemoRetention {
    private final JdbcClient jdbc;

    DemoRetention(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void requireDemoDatabase() {
        if (!jdbc.sql("""
                SELECT current_user = 'demo_app' AND current_database() IN ('agent_trust_demo','agent_trust_test')
                """).query(Boolean.class).single()) {
            throw new IllegalStateException("Demo retention requires a dedicated demo database and role");
        }
    }

    List<UUID> expired() {
        return jdbc.sql("""
                SELECT id FROM tasks WHERE created_at < now() - interval '24 hours'
                ORDER BY created_at, id LIMIT 100 FOR UPDATE SKIP LOCKED
                """).query(UUID.class).list();
    }

    // FK order matters. Never truncate a surviving task's signed history.
    private static final List<String> DELETE_CHILDREN = List.of(
            "DELETE FROM review_advice WHERE task_id IN (:ids)",
            "DELETE FROM mock_payments WHERE task_id IN (:ids)",
            "DELETE FROM meeting_bookings WHERE task_id IN (:ids)",
            "DELETE FROM orders WHERE task_id IN (:ids)",
            "DELETE FROM policy_decisions WHERE task_id IN (:ids)",
            "DELETE FROM settlement_conflicts WHERE task_id IN (:ids)",
            "DELETE FROM settlement_executions WHERE task_id IN (:ids)",
            "DELETE FROM settlement_conclusions WHERE task_id IN (:ids)",
            "DELETE FROM task_contracts WHERE task_id IN (:ids)",
            "DELETE FROM task_declarations WHERE task_id IN (:ids)",
            "DELETE FROM evidence_salts WHERE task_id IN (:ids)",
            "DELETE FROM evidence_messages WHERE task_id IN (:ids)",
            "DELETE FROM procurement_mandates WHERE task_id IN (:ids)",
            "DELETE FROM agent_exchanges WHERE task_id IN (:ids)",
            "DELETE FROM tool_dispatches WHERE task_id IN (:ids)",
            "DELETE FROM confirmation_runs WHERE task_id IN (:ids)",
            "DELETE FROM rejected_attempts WHERE task_id IN (:ids)",
            "DELETE FROM call_starts WHERE task_id IN (:ids)",
            "DELETE FROM execution_event_dependencies WHERE task_id IN (:ids)",
            "DELETE FROM execution_events WHERE task_id IN (:ids)",
            "DELETE FROM delegations WHERE task_id IN (:ids)",
            "DELETE FROM authorizations WHERE task_id IN (:ids)",
            "DELETE FROM user_intents WHERE task_id IN (:ids)");

    void remove(List<UUID> ids) {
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
