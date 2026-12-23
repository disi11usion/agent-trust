package com.agenttrust.remote;

import static com.agenttrust.remote.SettlementWire.*;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class SettlementStore {
    private final JdbcClient jdbc;

    public SettlementStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record VerdictRow(
            UUID attemptId,
            UUID requestId,
            UUID nonce,
            UUID conclusionId,
            byte[] queryBody,
            byte[] response,
            UUID eventId) {}

    record ResultRow(
            UUID requestId, UUID conclusionId, UUID executionId, UUID eventId, byte[] receipt, byte[] response) {}

    List<VerdictRow> verdicts(UUID task) {
        return jdbc.sql("""
                SELECT attempt_id,request_id,nonce,conclusion_id,query_body,response,event_id
                FROM settlement_conclusions WHERE task_id=:task
                """).param("task", task).query(VerdictRow.class).list();
    }

    List<ResultRow> results(UUID task) {
        return jdbc.sql("""
                SELECT request_id,conclusion_id,execution_id,event_id,receipt,response
                FROM settlement_executions WHERE task_id=:task
                """).param("task", task).query(ResultRow.class).list();
    }

    void save(Conclusion c, byte[] raw, byte[] signed, UUID event) {
        jdbc.sql("""
                INSERT INTO settlement_conclusions(task_id,attempt_id,request_id,nonce,conclusion_id,query_body,response,event_id)
                VALUES(:task,:attempt,:request,:nonce,:id,:raw,:response,:event)
                """)
                .param("task", c.taskId())
                .param("attempt", c.attemptId())
                .param("request", c.requestId())
                .param("nonce", c.nonce())
                .param("id", c.conclusionId())
                .param("raw", raw)
                .param("response", signed)
                .param("event", event)
                .update();
    }

    void save(Execution e, UUID conclusion, UUID event, byte[] raw, byte[] ack) {
        jdbc.sql("""
                INSERT INTO settlement_executions(task_id,request_id,conclusion_id,execution_id,event_id,receipt,response)
                VALUES(:task,:request,:id,:execution,:event,:raw,:response)
                """)
                .param("task", e.taskId())
                .param("request", e.requestId())
                .param("id", conclusion)
                .param("execution", e.executionId())
                .param("raw", raw)
                .param("response", ack)
                .param("event", event)
                .update();
    }

    void conflict(Execution e, byte[] raw) {
        jdbc.sql("""
                INSERT INTO settlement_conflicts(task_id,request_id,receipt)
                VALUES(:task,:request,:raw) ON CONFLICT DO NOTHING
                """)
                .param("task", e.taskId())
                .param("request", e.requestId())
                .param("raw", raw)
                .update();
    }

    record Conflict(UUID requestId, byte[] receipt) {}

    List<Conflict> conflicts(UUID task) {
        return jdbc.sql("SELECT request_id,receipt FROM settlement_conflicts WHERE task_id=:task")
                .param("task", task)
                .query(Conflict.class)
                .list();
    }
}
