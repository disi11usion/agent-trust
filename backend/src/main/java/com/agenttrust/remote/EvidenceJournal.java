package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.evidence.Canonical.sha256;
import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;

import com.agenttrust.evidence.HistoryAnchors;
import com.agenttrust.evidence.PlatformKeys;
import com.agenttrust.remote.EvidenceEvent.Stored;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
record EvidenceJournal(JdbcClient db, Registry registry, PlatformKeys keys, HistoryAnchors anchors) {
    private static final String EVENTS = """
 select e.*,p.envelope,p.mandate_id as permit_id,p.request_id as permit_target, m.kind,m.raw_body,m.response,m.attempt_id as message_key,d.raw_body as declaration,d.digest as declared,d.version as revision,
 (extract(epoch from e.occurred_at)*1000)::bigint as millis
 from execution_events e
 left join task_mandates p on p.task_id=e.task_id and p.event_id=e.id
 left join evidence_messages m on m.task_id=e.task_id and m.event_id=e.id
 left join task_declarations d on d.task_id=e.task_id and d.event_id=e.id
 where e.task_id=:task order by e.event_no
 """;

    UUID taskForEvent(UUID event) {
        return db.sql("select task_id from execution_events where id=:id")
                .param("id", event)
                .query(UUID.class)
                .optional()
                .orElseThrow(() -> new Denied(404, "EVENT"));
    }

    TaskHistory load(UUID task, String owner, boolean write) {
        var taskRow = db.sql(write ? "select * from tasks where id=:id for update" : "select * from tasks where id=:id")
                .param("id", task)
                .query((rs, i) -> new String[] {
                    rs.getString("user_id"),
                    rs.getString("original_request"),
                    rs.getString("domain_id"),
                    rs.getString("signed_head")
                })
                .optional()
                .orElseThrow(() -> new Denied(404, "TASK"));
        guard(PROFILE.equals(taskRow[2]) && (owner == null || owner.equals(taskRow[0])), 404, "TASK");
        var h = new TaskHistory(this, task, taskRow[0]);
        try {
            db.sql(EVENTS)
                    .param("task", task)
                    .query((rs, i) -> {
                        var e = new EvidenceEvent(
                                rs.getObject("id", UUID.class),
                                task,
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
                        var hash = e.hash();
                        byte[] response = rs.getBytes("signed_reply");
                        var head = EvidenceEvent.head(h.head(), hash, response);
                        require(e.eventNo() == i + 1
                                && rs.getInt("schema_version") == 4
                                && rs.getString("status").equals("RECORDED")
                                && hash.equals(rs.getString("event_hash"))
                                && head.equals(rs.getString("history_hash"))
                                && keys.verify(rs.getString("key_id"), head, rs.getString("signature")));
                        require(rs.getObject("root_event_id", UUID.class)
                                .equals(i == 0 ? e.id() : h.all.getFirst().id()));
                        var kind = rs.getString("kind");
                        byte[] raw = rs.getBytes("raw_body");
                        if (e.eventType().equals("DECLARE")) {
                            require(raw == null);
                            raw = rs.getBytes("declaration");
                            kind = "task-declaration";
                            require(sha256(raw).equals(rs.getString("declared"))
                                    && rs.getInt("revision") == num(e.input(), "version"));
                        } else if (raw != null)
                            require(Arrays.equals(response, rs.getBytes("response"))
                                    && rs.getObject("message_key", UUID.class).equals(id(e.input(), "messageKey")));
                        JsonNode body = null;
                        if (raw != null) {
                            require(sha256(raw).equals(str(e.input(), "messageDigest"))
                                    && kind.equals(str(e.input(), "kind")));
                            var signed = registry.open(kind, raw);
                            require(signed.actor().equals(e.agentId()) && task.equals(id(signed.data(), "taskId")));
                            body = signed.data();
                        } else require(!e.input().has("messageDigest"));
                        String replyKind = replyKind(e.eventType());
                        var reply = replyKind.isEmpty() ? null : platform(keys, replyKind, response);
                        if (e.eventType().matches("AUTHORIZE|RECONFIRM"))
                            require(Arrays.equals(rs.getBytes("envelope"), response)
                                    && id(reply, "mandateId").equals(rs.getObject("permit_id", UUID.class))
                                    && Objects.equals(
                                            rs.getObject("permit_target", UUID.class),
                                            e.eventType().equals("RECONFIRM") ? e.parentEventId() : null));
                        h.add(new Stored(e, hash, head, raw, response, body, reply));
                        return true;
                    })
                    .list();
            require(h.head().equals(taskRow[3])
                    && taskRow[1].equals(str(h.root().meta(), "originalRequest"))
                    && h.owner.equals(str(h.root().meta(), "owner")));
            new EvidenceAudit(h).verify();
            anchors.check(task, h.all.stream().map(Stored::historyHash).toList());
        } catch (RuntimeException invalid) {
            throw new Denied(422, "UNTRUSTED_EVIDENCE");
        }
        return h;
    }

    void persist(TaskHistory h, Stored s) {
        var e = s.event();
        db.sql("""
 insert into execution_events(id,task_id,event_no,root_event_id,parent_event_id,attempt_id,authorization_version,agent_id,event_type,action,
 input_summary,output_summary,status,occurred_at,source_type,schema_version,event_hash,history_hash,key_id,signature,signed_reply)
 values(:id,:task,:n,:root,:parent,:attempt,:v,:agent,:type,:action,cast(:input as jsonb),cast(:output as jsonb),'RECORDED',
 to_timestamp(:at/1000.0),:source,4,:hash,:head,:key,:sig,:reply)
 """)
                .param("id", s.id())
                .param("task", h.task)
                .param("n", e.eventNo())
                .param("root", h.all.isEmpty() ? s.id() : h.root().id())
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
                .param("key", keys.keyId)
                .param("sig", keys.sign(s.historyHash()))
                .param("reply", s.response())
                .update();
        if (s.type().matches("AUTHORIZE|RECONFIRM")) {
            db.sql(
                            "insert into task_mandates(task_id,authorization_version,event_id,mandate_id,envelope,request_id) values(:t,:v,:e,:m,:r,:id)")
                    .param("t", h.task)
                    .param("v", e.authorizationVersion())
                    .param("e", s.id())
                    .param("m", id(s.reply(), "mandateId"))
                    .param("r", s.response())
                    .param("id", s.type().equals("AUTHORIZE") ? null : e.parentEventId())
                    .update();
        }
        if (s.raw() != null) {
            if (s.type().equals("DECLARE")) {
                db.sql(
                                "insert into task_declarations(task_id,version,event_id,raw_body,digest) values(:t,:v,:id,:raw,:d)")
                        .param("t", h.task)
                        .param("v", num(s.meta(), "version"))
                        .param("id", s.id())
                        .param("raw", s.raw())
                        .param("d", sha256(s.raw()))
                        .update();
            } else
                db.sql("""
 insert into evidence_messages(task_id,authorization_version,attempt_id,event_id,kind,raw_body,response,mandate_id)
 values(:t,:v,:k,:id,:kind,:raw,:reply,:mandate)
 """)
                        .param("t", h.task)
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
                .param("t", h.task)
                .update();
        h.add(s);
    }
}
