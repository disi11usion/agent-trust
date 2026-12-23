package com.agenttrust.evidence;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ConfirmationRepository {
    private final JdbcClient jdbc;

    public ConfirmationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Run(
            UUID taskId,
            UUID rootEventId,
            String fingerprint,
            String keyId,
            String signature,
            UUID eventId,
            UUID followUp,
            String resultKey,
            String resultSignature) {
        public String resultDigest(Evidence event, UUID next, String key) {
            return Canonical.hash("confirmation-result-v1", fingerprint, event.id(), event.historyHash(), next, key);
        }
    }

    public Optional<Run> find(UUID task) {
        return jdbc.sql("""
                SELECT task_id,root_event_id,fingerprint,key_id,signature,event_id,follow_up,result_key,result_signature
                FROM confirmation_runs WHERE task_id=:task
                """).param("task", task).query(Run.class).optional();
    }
}
