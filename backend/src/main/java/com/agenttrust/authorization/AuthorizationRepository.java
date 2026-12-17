package com.agenttrust.authorization;

import com.agenttrust.task.Task;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AuthorizationRepository {
    private final JdbcClient jdbc;

    public AuthorizationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void appendIntent(UUID task, int version, Intent intent) {
        jdbc.sql("""
                INSERT INTO user_intents(task_id,version,intent_type,product_category,max_budget_minor,currency,max_quantity)
                VALUES (:task,:version,:type,'MECHANICAL_KEYBOARD',:budget,'CNY',1)
                """)
                .param("task", task)
                .param("version", version)
                .param("type", intent.type().name())
                .param("budget", intent.maximumBudget())
                .update();
    }

    public boolean matchesIntent(UUID task, int version, Intent intent) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM user_intents WHERE task_id=:task AND version=:version
                    AND intent_type=:type AND product_category='MECHANICAL_KEYBOARD' AND currency='CNY'
                    AND max_quantity=1 AND max_budget_minor IS NOT DISTINCT FROM :budget)
                """)
                .param("task", task)
                .param("version", version)
                .param("type", intent.type().name())
                .param("budget", intent.maximumBudget())
                .query(Boolean.class)
                .single();
    }

    public Grant authorize(Task task, int version, Intent intent) {
        jdbc.sql("""
                INSERT INTO authorizations(task_id,user_id,version,intent_version,allowed_actions,
                                           max_budget_minor,currency,max_quantity,confirmed_at,expires_at)
                SELECT :task,:user,:version,:version,string_to_array(:actions,','),:budget,'CNY',1,
                       confirmed,confirmed+interval '1 hour' FROM (SELECT clock_timestamp() AS confirmed) t
                """)
                .param("task", task.id())
                .param("user", task.userId())
                .param("version", version)
                .param("actions", String.join(",", intent.actions()))
                .param("budget", intent.maximumBudget())
                .update();
        return grant(task.id(), version);
    }

    public Grant grant(UUID task, int version) {
        return jdbc.sql("""
                SELECT id,task_id,user_id,version,intent_version,array_to_string(allowed_actions,',') AS actions,
                       max_budget_minor AS maximum_budget,currency,max_quantity AS quantity,max_executions AS executions,
                       confirmed_at AS confirmed,expires_at AS expires,revoked_at AS revoked
                FROM authorizations WHERE task_id=:task AND version=:version
                """)
                .param("task", task)
                .param("version", version)
                .query(Grant.class)
                .single();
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
