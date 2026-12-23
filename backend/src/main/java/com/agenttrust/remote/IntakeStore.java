package com.agenttrust.remote;

import static com.agenttrust.remote.IntakeProtocol.*;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class IntakeStore {
    private final JdbcClient jdbc;

    IntakeStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record Row(UUID attemptId, String kind, UUID eventId, byte[] rawBody, byte[] response) {}

    boolean lock(UUID task) {
        return jdbc.sql("SELECT domain_id FROM tasks WHERE id=:task FOR UPDATE")
                .param("task", task)
                .query(String.class)
                .optional()
                .filter(com.agenttrust.procurement.ProcurementDomain.ID::equals)
                .isPresent();
    }

    List<Row> rows(UUID task) {
        return jdbc.sql("""
                SELECT attempt_id,kind,event_id,raw_body,response FROM evidence_messages WHERE task_id=:task
                """).param("task", task).query(Row.class).list();
    }

    void save(Signed signed, UUID event, byte[] response) {
        jdbc.sql("""
                INSERT INTO evidence_messages(task_id,attempt_id,kind,event_id,raw_body,response)
                VALUES (:task,:attempt,:kind,:event,:raw,:response)
                """)
                .param("task", signed.message().taskId())
                .param("attempt", signed.message().attemptId())
                .param("kind", signed.kind())
                .param("event", event)
                .param("raw", signed.raw())
                .param("response", response)
                .update();
    }

    void reject(String kind, byte[] raw, String reason) {
        jdbc.sql("""
                INSERT INTO evidence_rejections(kind,raw_body,reason) VALUES (:kind,:raw,:reason)
                """)
                .param("kind", kind)
                .param("raw", raw)
                .param("reason", reason)
                .update();
    }
}
