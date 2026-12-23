package com.agenttrust.task;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
public class TaskRepository {
    private final JdbcClient jdbc;

    public TaskRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Target(UUID taskId, long eventNo) {}

    public Task create(String user, String request, String domain) {
        return jdbc.sql("""
                INSERT INTO tasks(user_id, original_request, status, domain_id)
                VALUES (:user,:request,'PENDING_CONFIRMATION',:domain) RETURNING id,user_id,original_request,status,domain_id
                """)
                .param("user", user)
                .param("request", request)
                .param("domain", domain)
                .query(Task.class)
                .single();
    }

    public boolean fresh(Instant submitted) {
        return jdbc.sql("SELECT clock_timestamp() < :submitted + interval '1 hour'")
                .param("submitted", submitted.atOffset(ZoneOffset.UTC))
                .query(Boolean.class)
                .single();
    }

    public record TaskSummary(
            UUID id,
            String originalRequest,
            TaskStatus status,
            String domainId,
            boolean paid,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean external) {}

    // Display hint only. The unique (task_id, event_no) index identifies the single ROOT candidate.
    public List<TaskSummary> history(String user) {
        return jdbc.sql("""
                SELECT t.id,t.original_request,t.status,t.domain_id,EXISTS (
                    SELECT 1 FROM mock_payments p WHERE p.task_id=t.id
                ) AS paid, (
                    SELECT true FROM execution_events r
                    WHERE r.task_id=t.id AND r.event_no=1 AND r.event_type='ROOT'
                      AND r.schema_version=3 AND r.output_summary->>'flow'='external'
                ) AS external
                FROM tasks t WHERE t.user_id=:user ORDER BY t.created_at DESC LIMIT 100
                """).param("user", user).query(TaskSummary.class).list();
    }

    public List<UUID> inventory() {
        return jdbc.sql("""
                SELECT id FROM tasks ORDER BY id
                """).query(UUID.class).list();
    }

    public Optional<Task> anchoredTask(UUID id) {
        return jdbc.sql("""
                SELECT id,user_id,original_request,status,domain_id FROM tasks WHERE id=:id
                """).param("id", id).query(Task.class).optional();
    }

    public Task owned(UUID task, String user) {
        return jdbc.sql("""
                SELECT id,user_id,original_request,status,domain_id FROM tasks WHERE id=:task AND user_id=:user
                """)
                .param("task", task)
                .param("user", user)
                .query(Task.class)
                .optional()
                .orElseThrow(this::missing);
    }

    public Task tryRecoveryLock(UUID task, String user) {
        owned(task, user);
        return jdbc.sql("""
                SELECT id,user_id,original_request,status,domain_id FROM tasks
                WHERE id=:task AND user_id=:user FOR UPDATE SKIP LOCKED
                """)
                .param("task", task)
                .param("user", user)
                .query(Task.class)
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "IN_FLIGHT"));
    }

    public Task lock(UUID task, String user) {
        return jdbc.sql("""
                SELECT id,user_id,original_request,status,domain_id FROM tasks WHERE id=:task AND user_id=:user FOR UPDATE
                """)
                .param("task", task)
                .param("user", user)
                .query(Task.class)
                .optional()
                .orElseThrow(this::missing);
    }

    public Target target(UUID event, String user) {
        return target(event, user, false);
    }

    public Target target(UUID event, String user, boolean review) {
        return jdbc.sql("""
                SELECT e.task_id,e.event_no FROM execution_events e JOIN tasks t ON t.id=e.task_id
                WHERE e.id=:event AND t.user_id=:user
                  AND (e.event_type='EXEC_REQ' OR (:review AND e.event_type='FAILURE'))
                  AND (e.schema_version IN (1,2) OR (:review AND e.schema_version=3))
                """)
                .param("event", event)
                .param("review", review)
                .param("user", user)
                .query(Target.class)
                .optional()
                .orElseThrow(this::missing);
    }

    private ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    public void transition(Task task, TaskStatus status) {
        int changed = jdbc.sql("""
                UPDATE tasks SET status=:status, updated_at=clock_timestamp() WHERE id=:task AND status=:old
                """)
                .param("task", task.id())
                .param("status", status.name())
                .param("old", task.status().name())
                .update();
        if (changed != 1) throw new IllegalStateException("Concurrent transition");
    }
}
