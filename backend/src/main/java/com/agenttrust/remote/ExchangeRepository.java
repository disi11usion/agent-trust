package com.agenttrust.remote;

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

    Map<UUID, Row> load(UUID task) {
        var map = new HashMap<UUID, Row>();
        for (var row : jdbc.sql("""
                SELECT attempt_id,ticket,response FROM agent_exchanges WHERE task_id=:task
                """).param("task", task).query(Row.class).list()) map.put(row.attemptId(), row);
        return map;
    }
}
