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

    record Row(
            UUID mandateId,
            int authorizationVersion,
            UUID attemptId,
            String kind,
            UUID eventId,
            byte[] rawBody,
            byte[] response) {}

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
                SELECT mandate_id,authorization_version,attempt_id,kind,event_id,raw_body,response FROM evidence_messages WHERE task_id=:task
                """).param("task", task).query(Row.class).list();
    }

    void save(Signed signed, UUID mandate, int version, UUID event, byte[] response) {
        jdbc.sql("""
                INSERT INTO evidence_messages(mandate_id,task_id,authorization_version,attempt_id,kind,event_id,raw_body,response)
                VALUES (:mandate,:task,:version,:attempt,:kind,:event,:raw,:response)
                """)
                .param("task", signed.message().taskId())
                .param("mandate", mandate)
                .param("version", version)
                .param("attempt", signed.message().attemptId())
                .param("kind", signed.kind())
                .param("event", event)
                .param("raw", signed.raw())
                .param("response", response)
                .update();
    }

    record Stored(int authorizationVersion, UUID eventId, UUID mandateId, UUID paymentRequestId, byte[] envelope) {}

    List<Stored> mandates(UUID task) {
        return jdbc.sql("""
                SELECT authorization_version,event_id,mandate_id,payment_request_id,envelope FROM procurement_mandates
                WHERE task_id=:task ORDER BY authorization_version
                """).param("task", task).query(Stored.class).list();
    }

    void issue(com.agenttrust.evidence.Evidence grant, Permit permit, byte[] bytes) {
        jdbc.sql("""
                INSERT INTO procurement_mandates(task_id,authorization_version,event_id,mandate_id,envelope,payment_request_id)
                VALUES (:task,:version,:event,:id,:raw,:payment)
                """)
                .param("task", grant.taskId())
                .param("version", grant.authorizationVersion())
                .param("event", grant.id())
                .param("id", permit.mandateId())
                .param("payment", "PAYMENT".equals(permit.purpose()) ? UUID.fromString(permit.target()) : null)
                .param("raw", bytes)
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
