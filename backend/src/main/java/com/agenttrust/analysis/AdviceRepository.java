package com.agenttrust.analysis;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class AdviceRepository {
    private final JdbcClient jdbc;

    AdviceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    UUID append(UUID task, UUID event, String snapshot, ReviewAdvisor.Suggestion advice) {
        return jdbc.sql("""
            INSERT INTO review_advice(task_id,event_id,snapshot,provider,status,focus)
            VALUES(:task,:event,:snapshot,'LOCAL_MOCK',:status,:focus) RETURNING id
            """)
                .param("task", task)
                .param("event", event)
                .param("snapshot", snapshot)
                .param("status", advice.status().name())
                .param("focus", advice.focus().name())
                .query(UUID.class)
                .single();
    }
}
