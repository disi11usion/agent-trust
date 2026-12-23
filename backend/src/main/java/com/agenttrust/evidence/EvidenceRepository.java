package com.agenttrust.evidence;

import static com.agenttrust.evidence.Evidence.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Repository
public class EvidenceRepository {
    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public EvidenceRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void append(Evidence e, List<Edge> edges) {
        jdbc.sql("""
                INSERT INTO execution_events
                  (id, task_id, root_event_id, event_no, event_type, agent_id, parent_event_id,
                   attempt_id, delegation_id, authorization_version, action, input_summary, output_summary,
                   source_type, status, occurred_at, schema_version, event_hash, history_hash, key_id, signature)
                VALUES (:id,:task,:root,:n,:type,:actor,:parent,:attempt,:delegation,:version,:action,
                        CAST(:input AS jsonb), CAST(:output AS jsonb),:source,:status,:time,:schema,:hash,:history,:key,:proof)
                """)
                .param("id", e.id())
                .param("task", e.taskId())
                .param("root", e.rootEventId())
                .param("n", e.eventNo())
                .param("type", e.eventType().name())
                .param("actor", e.agentId())
                .param("parent", e.parentEventId())
                .param("attempt", e.attemptId())
                .param("delegation", e.delegationId())
                .param("version", e.authorizationVersion())
                .param("action", e.action())
                .param("input", json.writeValueAsString(e.input()))
                .param("output", json.writeValueAsString(e.output()))
                .param("source", e.sourceType().name())
                .param("status", e.status())
                .param("time", e.occurredAt().atOffset(ZoneOffset.UTC))
                .param("schema", e.schemaVersion())
                .param("hash", e.eventHash())
                .param("history", e.historyHash())
                .param("key", e.keyId())
                .param("proof", e.signature())
                .update();
        if (!edges.isEmpty()) {
            jdbc.sql("""
                    INSERT INTO execution_event_dependencies(task_id,event_id,upstream_id,kind)
                    SELECT :task,:id,upstream,kind FROM unnest(:sources,:kinds) AS refs(upstream,kind)
                    """)
                    .param("task", e.taskId())
                    .param("id", e.id())
                    .param("sources", edges.stream().map(Edge::upstreamId).toArray(UUID[]::new))
                    .param(
                            "kinds",
                            edges.stream().map(edge -> edge.kind().name()).toArray(String[]::new))
                    .update();
        }
    }

    public UUID delegate(UUID task, int version, String actor, String permission) {
        return jdbc.sql("""
                INSERT INTO delegations (task_id,authorization_version,agent_id,effective_actions,delegable_actions)
                VALUES (:task,:version,:actor,string_to_array(:permission,','),'{}') RETURNING id
                """)
                .param("task", task)
                .param("version", version)
                .param("actor", actor)
                .param("permission", permission)
                .query(UUID.class)
                .single();
    }

    public boolean containsEvent(UUID task, UUID id) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM execution_events WHERE task_id=:task AND id=:id)")
                .param("task", task)
                .param("id", id)
                .query(Boolean.class)
                .single();
    }

    public List<Evidence> events(UUID task, long boundary) {
        return jdbc.sql("""
                SELECT e.*, a.id AS authorization_id FROM execution_events e
                LEFT JOIN authorizations a ON a.task_id=e.task_id AND a.version=e.authorization_version
                WHERE e.task_id=:task AND e.event_no<=:boundary ORDER BY e.event_no LIMIT 1025
                """)
                .param("task", task)
                .param("boundary", boundary)
                .query(this::event)
                .list();
    }

    public List<Edge> edges(UUID task, long boundary) {
        return jdbc.sql("""
                SELECT d.event_id,d.upstream_id,d.kind FROM execution_event_dependencies d
                JOIN execution_events e ON e.task_id=d.task_id AND e.id=d.event_id
                WHERE d.task_id=:task AND e.event_no<=:boundary
                ORDER BY d.event_id,d.kind,d.upstream_id LIMIT 4097
                """)
                .param("task", task)
                .param("boundary", boundary)
                .query((rs, _) ->
                        new Edge(uuid(rs, "event_id"), uuid(rs, "upstream_id"), Relation.valueOf(rs.getString("kind"))))
                .list();
    }

    /** Diagnostic projection only. Never turn malformed summaries into valid signed string fields. */
    public List<tools.jackson.databind.JsonNode> storedGraphRows(UUID task) {
        return jdbc.sql("""
                SELECT jsonb_build_object(
                    'id',e.id,'taskId',e.task_id,'rootEventId',e.root_event_id,'eventNo',e.event_no,
                    'eventType',e.event_type,'agentId',e.agent_id,'parentEventId',e.parent_event_id,
                    'attemptId',e.attempt_id,'delegationId',e.delegation_id,'authorizationId',a.id,
                    'authorizationVersion',e.authorization_version,'action',e.action,
                    'input',e.input_summary,'output',e.output_summary,'sourceType',e.source_type,
                    'status',e.status,'occurredAt',e.occurred_at,'schemaVersion',e.schema_version,
                    'eventHash',e.event_hash,'historyHash',e.history_hash,'keyId',e.key_id,'signature',e.signature
                )::text FROM execution_events e LEFT JOIN authorizations a
                    ON a.task_id=e.task_id AND a.version=e.authorization_version
                WHERE e.task_id=:task ORDER BY e.event_no LIMIT 1025
                """)
                .param("task", task)
                .query((row, _) -> json.readTree(row.getString(1)))
                .list();
    }

    private Evidence event(ResultSet rs, int row) throws SQLException {
        try {
            return decode(rs);
        } catch (IllegalArgumentException | NullPointerException | tools.jackson.core.JacksonException malformed) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Malformed evidence");
        }
    }

    private Evidence decode(ResultSet rs) throws SQLException {
        return new Evidence(
                uuid(rs, "id"),
                uuid(rs, "task_id"),
                uuid(rs, "root_event_id"),
                rs.getLong("event_no"),
                Kind.valueOf(rs.getString("event_type")),
                rs.getString("agent_id"),
                uuid(rs, "parent_event_id"),
                uuid(rs, "attempt_id"),
                uuid(rs, "delegation_id"),
                uuid(rs, "authorization_id"),
                rs.getObject("authorization_version", Integer.class),
                rs.getString("action"),
                fields(rs.getString("input_summary")),
                fields(rs.getString("output_summary")),
                Source.valueOf(rs.getString("source_type")),
                rs.getString("status"),
                rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                rs.getInt("schema_version"),
                rs.getString("event_hash"),
                rs.getString("history_hash"),
                rs.getString("key_id"),
                rs.getString("signature"));
    }

    private Map<String, String> fields(String text) {
        var result = new HashMap<String, String>();
        json.readValue(text, new TypeReference<Map<String, Object>>() {}).forEach((key, value) -> {
            if (!(value instanceof String s)) throw new IllegalArgumentException("Non-string evidence field");
            result.put(key, s);
        });
        return result;
    }

    private static UUID uuid(ResultSet rs, String field) throws SQLException {
        return rs.getObject(field, UUID.class);
    }
}
