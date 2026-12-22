package com.agenttrust.evidence;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class CallStartRepository {
    private final JdbcClient jdbc;

    public CallStartRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void append(CallStart start) {
        int inserted = jdbc.sql("""
                INSERT INTO call_starts(task_id,root_event_id,call_key,attempt_id,start_event_id,start_kind,
                    authorization_version,agent_id,action,started_at,event_hash,schema_version,key_id,signature)
                VALUES (:taskId,:rootEventId,:callKey,:attemptId,:startEventId,:startKind,
                    :authorizationVersion,:agentId,:action,:startedAt,:eventHash,:schemaVersion,:keyId,:signature)
                """).paramSource(start).update();
        if (inserted != 1) throw new IllegalStateException("Call start was not recorded");
    }

    void append(RejectedAttempt row) {
        if (jdbc.sql("""
            INSERT INTO rejected_attempts(task_id,root_event_id,attempt_id,caller_event_id,caller_event_hash,
                agent_id,action,authorization_id,authorization_version,authorization_digest,request_digest,
                reason_code,occurred_at,schema_version,key_id,signature)
            VALUES (:taskId,:rootEventId,:attemptId,:callerEventId,:callerEventHash,:agentId,:action,
                :authorizationId,:authorizationVersion,:authorizationDigest,:requestDigest,:reasonCode,
                :occurredAt,:schemaVersion,:keyId,:signature)
            """).paramSource(row).update() != 1) throw new IllegalStateException("Missing rejection");
    }

    public List<RejectedAttempt> rejections(UUID task) {
        return jdbc.sql("""
            SELECT task_id,root_event_id,attempt_id,caller_event_id,caller_event_hash,agent_id,action,
                authorization_id,authorization_version,authorization_digest,request_digest,reason_code,
                occurred_at,schema_version,key_id,signature
            FROM rejected_attempts WHERE task_id=:task ORDER BY occurred_at,attempt_id
            """).param("task", task).query(RejectedAttempt.class).list();
    }

    public List<CallStart> starts(UUID task) {
        return jdbc.sql("""
                SELECT task_id,root_event_id,call_key,attempt_id,start_event_id,start_kind,
                    authorization_version,agent_id,action,started_at,event_hash,schema_version,key_id,signature
                FROM call_starts WHERE task_id=:task ORDER BY started_at,attempt_id
                """).param("task", task).query(CallStart.class).list();
    }
}
