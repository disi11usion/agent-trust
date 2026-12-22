package com.agenttrust.remote;

import static com.agenttrust.shared.Preconditions.require;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ExchangeRepository {
    private final JdbcClient jdbc;

    public ExchangeRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record Row(UUID attemptId, byte[] ticket, byte[] response) {}

    void issue(UUID task, UUID attempt, byte[] ticket) {
        require(jdbc.sql("""
                INSERT INTO agent_exchanges(task_id,attempt_id,ticket) VALUES (:task,:attempt,:ticket)
                """)
                        .param("task", task)
                        .param("attempt", attempt)
                        .param("ticket", ticket)
                        .update()
                == 1);
    }

    void receive(UUID task, UUID attempt, byte[] raw) {
        require(jdbc.sql("""
                UPDATE agent_exchanges SET response=:raw
                WHERE task_id=:task AND attempt_id=:attempt AND response IS NULL
                """)
                        .param("task", task)
                        .param("attempt", attempt)
                        .param("raw", raw)
                        .update()
                == 1);
    }

    Map<UUID, Row> load(UUID task) {
        var map = new HashMap<UUID, Row>();
        for (var row : jdbc.sql("""
                SELECT attempt_id,ticket,response FROM agent_exchanges WHERE task_id=:task
                """).param("task", task).query(Row.class).list()) map.put(row.attemptId(), row);
        return map;
    }
}
