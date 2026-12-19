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
        public static Run start(Evidence root, String fingerprint, PlatformKeys keys) {
            return new Run(
                    root.taskId(), root.id(), fingerprint, keys.keyId, keys.sign(fingerprint), null, null, null, null);
        }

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

    void claim(Run run) {
        int rows = jdbc.sql("""
                INSERT INTO confirmation_runs(task_id,root_event_id,fingerprint,key_id,signature)
                VALUES (:taskId,:rootEventId,:fingerprint,:keyId,:signature)
                """).paramSource(run).update();
        if (rows != 1) throw new IllegalStateException("Missing confirmation claim");
    }

    public void complete(Run run, Evidence event, UUID next, PlatformKeys keys) {
        int rows = jdbc.sql("""
                UPDATE confirmation_runs SET event_id=:event,follow_up=:next,result_key=:key,result_signature=:signature
                WHERE task_id=:task AND fingerprint=:fingerprint AND event_id IS NULL
                """)
                .param("event", event.id())
                .param("next", next)
                .param("key", keys.keyId)
                .param("signature", keys.sign(run.resultDigest(event, next, keys.keyId)))
                .param("task", run.taskId())
                .param("fingerprint", run.fingerprint())
                .update();
        if (rows != 1) throw new IllegalStateException("Confirmation claim changed");
    }
}
