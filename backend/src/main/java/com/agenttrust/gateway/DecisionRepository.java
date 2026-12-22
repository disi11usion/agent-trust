package com.agenttrust.gateway;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.trace.TraceReport.Finding;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

@Repository
public class DecisionRepository {
    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public DecisionRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public UUID decide(Evidence event, Assessment result) {
        return jdbc.sql("""
                INSERT INTO policy_decisions(task_id,event_id,action,decision,reason_code,
                                             first_deviation_event_id,rule_results,request_hash)
                VALUES (:task,:event,:action,:decision,:reason,:deviation,CAST(:rules AS jsonb),:hash) RETURNING id
                """)
                .param("task", event.taskId())
                .param("event", event.id())
                .param("action", event.action())
                .param("decision", result.decision().name())
                .param("reason", result.reasonCode())
                .param("deviation", result.firstDeviation())
                .param("rules", json.writeValueAsString(result.findings()))
                .param("hash", event.requestHash())
                .query(UUID.class)
                .single();
    }

    public List<Decision> decisions(UUID task) {
        return jdbc.sql("""
                SELECT id,event_id,action,decision,reason_code,first_deviation_event_id,request_hash,
                    rule_results::text AS details
                FROM policy_decisions WHERE task_id=:task ORDER BY created_at
                """)
                .param("task", task)
                .query((r, n) -> new Decision(
                        r.getObject("id", UUID.class),
                        r.getObject("event_id", UUID.class),
                        r.getString("action"),
                        Verdict.valueOf(r.getString("decision")),
                        r.getString("reason_code"),
                        r.getObject("first_deviation_event_id", UUID.class),
                        r.getString("request_hash"),
                        readFindings(r.getString("details"))))
                .list();
    }

    private List<Finding> readFindings(String data) {
        try {
            var rows = List.copyOf(Arrays.asList(json.readValue(data, Finding[].class)));
            // Reject ignored properties, missing keys and value coercion before comparing the signed digest.
            return json.readTree(data).equals(json.valueToTree(rows)) ? rows : null;
        } catch (tools.jackson.core.JacksonException | IllegalArgumentException | NullPointerException malformed) {
            return null;
        }
    }
}
