package com.agenttrust.persistence;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ClientRepository {
    private final JdbcClient db;

    ClientRepository(JdbcClient db) {
        this.db = db;
    }

    public record Original(UUID taskId, UUID eventId, byte[] rawBody) {}

    public Optional<Original> lockMessage(UUID message) {
        db.sql("SELECT pg_advisory_xact_lock(hashtextextended(CAST(:message AS text),76))")
                .param("message", message)
                .query()
                .singleRow();
        return db.sql("SELECT task_id,event_id,raw_body FROM client_messages WHERE message_id=:message")
                .param("message", message)
                .query(Original.class)
                .optional();
    }
}
