package com.agenttrust.persistence;

import static com.agenttrust.contract.Contract.JSON;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.protocol.Wire.*;

import com.agenttrust.protocol.EvidenceEvent;
import com.agenttrust.protocol.EvidenceEvent.Stored;
import java.util.*;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class EventRepository {
    private final JdbcClient db;

    EventRepository(JdbcClient db) {
        this.db = db;
    }

    public record EventRow(
            EvidenceEvent event,
            int schema,
            String status,
            String hash,
            String head,
            String keyId,
            String signature,
            UUID root,
            byte[] reply,
            byte[] envelope,
            UUID permit,
            UUID target,
            String kind,
            byte[] raw,
            byte[] response,
            UUID messageKey,
            byte[] declaration,
            String declared,
            int revision,
            UUID clientMessage,
            String clientKind,
            byte[] clientRaw) {}

    private static final RowMapper<EventRow> EVENT = (rs, i) -> {
        var e = new EvidenceEvent(
                rs.getObject("id", UUID.class),
                rs.getObject("task_id", UUID.class),
                rs.getLong("event_no"),
                rs.getObject("parent_event_id", UUID.class),
                rs.getObject("attempt_id", UUID.class),
                rs.getObject("authorization_version", Integer.class),
                rs.getString("agent_id"),
                rs.getString("event_type"),
                rs.getString("action"),
                rs.getString("source_type"),
                JSON.readTree(rs.getString("input_summary")),
                JSON.readTree(rs.getString("output_summary")),
                rs.getLong("millis"));

        return new EventRow(
                e,
                rs.getInt("schema_version"),
                rs.getString("status"),
                rs.getString("event_hash"),
                rs.getString("history_hash"),
                rs.getString("key_id"),
                rs.getString("signature"),
                rs.getObject("root_event_id", UUID.class),
                rs.getBytes("signed_reply"),
                rs.getBytes("envelope"),
                rs.getObject("permit_id", UUID.class),
                rs.getObject("permit_target", UUID.class),
                rs.getString("kind"),
                rs.getBytes("raw_body"),
                rs.getBytes("response"),
                rs.getObject("message_key", UUID.class),
                rs.getBytes("declaration"),
                rs.getString("declared"),
                rs.getInt("revision"),
                rs.getObject("client_message", UUID.class),
                rs.getString("client_kind"),
                rs.getBytes("client_raw"));
    };

    public List<EventRow> history(Collection<UUID> tasks) {
        return db.sql(Sql.load("evidence/history"))
                .param("tasks", tasks)
                .query(EVENT)
                .list();
    }

    public record Salt(UUID taskId, UUID eventId, String field, byte[] salt) {}

    public List<Salt> salts(Collection<UUID> tasks) {
        return db.sql("SELECT task_id, event_id, field, salt FROM evidence_salts WHERE task_id IN (:tasks)")
                .param("tasks", tasks)
                .query(Salt.class)
                .list();
    }

    public void saveSalts(UUID task, UUID event, Map<String, byte[]> salts) {
        if (salts.isEmpty()) return;
        db.sql(Sql.load("evidence/salts"))
                .param("task", task)
                .param("event", event)
                .param("salts", JSON.writeValueAsString(salts))
                .update();
    }

    public Optional<byte[]> ticket(UUID task, UUID attempt) {
        return db.sql(
                        "SELECT signed_reply FROM execution_events WHERE task_id=:task AND attempt_id=:attempt AND event_type='ACCEPT'")
                .param("task", task)
                .param("attempt", attempt)
                .query(byte[].class)
                .optional();
    }

    public void reject(String kind, byte[] raw, String reason) {
        db.sql("INSERT INTO evidence_rejections (kind, raw_body, reason) VALUES (:kind, :raw, :reason)")
                .param("kind", kind)
                .param("raw", raw)
                .param("reason", reason)
                .update();
    }

    public void append(Stored s, UUID root, String key, String signature) {
        var e = s.event();
        db.sql(Sql.load("evidence/append"))
                .param("id", s.id())
                .param("task", e.taskId())
                .param("n", e.eventNo())
                .param("root", root)
                .param("parent", e.parentEventId())
                .param("attempt", e.attemptId())
                .param("v", e.authorizationVersion())
                .param("agent", s.agent())
                .param("type", s.type())
                .param("action", s.action())
                .param("input", canonical(e.input()))
                .param("output", canonical(e.output()))
                .param("at", e.at())
                .param("source", e.sourceType())
                .param("hash", s.eventHash())
                .param("head", s.historyHash())
                .param("key", key)
                .param("sig", signature)
                .param("reply", s.response())
                .update();
        if (s.type().matches("AUTHORIZE|RECONFIRM")) {
            db.sql(Sql.load("evidence/mandate"))
                    .param("t", e.taskId())
                    .param("v", e.authorizationVersion())
                    .param("e", s.id())
                    .param("m", id(s.reply(), "mandateId"))
                    .param("r", s.response())
                    .param("id", s.type().equals("AUTHORIZE") ? null : e.parentEventId())
                    .update();
        }
        if (s.client() != null) {
            var client = s.client();
            db.sql("""
                    INSERT INTO client_messages(message_id,task_id,event_id,kind,raw_body)
                    VALUES (:m,:t,:e,:k,:r)
                    """)
                    .param("m", client.messageId())
                    .param("t", e.taskId())
                    .param("e", s.id())
                    .param("k", client.kind())
                    .param("r", client.raw())
                    .update();
        }
        if (s.raw() != null) {
            if (s.type().equals("DECLARE")) {
                db.sql(Sql.load("evidence/declaration"))
                        .param("t", e.taskId())
                        .param("v", num(s.meta(), "version"))
                        .param("id", s.id())
                        .param("raw", s.raw())
                        .param("d", sha256(s.raw()))
                        .update();
            } else
                db.sql(Sql.load("evidence/message"))
                        .param("t", e.taskId())
                        .param("v", e.authorizationVersion())
                        .param("k", id(s.meta(), "messageKey"))
                        .param("id", s.id())
                        .param("kind", str(s.meta(), "kind"))
                        .param("mandate", s.type().equals("END") ? s.attempt() : null)
                        .param("raw", s.raw())
                        .param("reply", s.response())
                        .update();
        }
        db.sql("update tasks set signed_head=:head,updated_at=clock_timestamp() where id=:t")
                .param("head", s.historyHash())
                .param("t", e.taskId())
                .update();
    }
}
