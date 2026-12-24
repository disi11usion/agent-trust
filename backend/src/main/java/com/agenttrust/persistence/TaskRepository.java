package com.agenttrust.persistence;

import static com.agenttrust.protocol.Wire.PROFILE;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class TaskRepository {
    private final JdbcClient db;

    TaskRepository(JdbcClient db) {
        this.db = db;
    }

    public record Summary(UUID id, String originalRequest) {}

    public record Header(UUID id, String userId, String originalRequest, String domainId, String signedHead) {}

    public List<Summary> recent(String owner) {
        return db.sql(Sql.load("task/recent"))
                .param("owner", owner)
                .param("profile", PROFILE)
                .query(Summary.class)
                .list();
    }

    public void create(UUID id, String owner, String request) {
        db.sql(Sql.load("task/create"))
                .param("id", id)
                .param("owner", owner)
                .param("request", request)
                .param("profile", PROFILE)
                .update();
    }

    public List<UUID> allIds() {
        return db.sql("SELECT id FROM tasks").query(UUID.class).list();
    }

    public Optional<UUID> taskForEvent(UUID event) {
        return db.sql("SELECT task_id FROM execution_events WHERE id=:event")
                .param("event", event)
                .query(UUID.class)
                .optional();
    }

    private static final String HEADER = "SELECT id, user_id, original_request, domain_id, signed_head FROM tasks";

    public List<Header> headers(Collection<UUID> ids) {
        return db.sql(HEADER + " WHERE id IN (:ids)")
                .param("ids", ids)
                .query(Header.class)
                .list();
    }

    public Optional<Header> lock(UUID id) {
        return db.sql(HEADER + " WHERE id=:id FOR UPDATE")
                .param("id", id)
                .query(Header.class)
                .optional();
    }
}
