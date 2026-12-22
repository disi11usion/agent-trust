package com.agenttrust.evidence;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.shared.Preconditions.require;

import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

/** Always lock the task first. The lease fences writers, never authorizes a tool. */
@Repository
public class DispatchRepository {
    private final JdbcClient jdbc;

    public DispatchRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Lease(UUID owner, boolean live) {}

    private static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT);
    }

    public Lease lease(UUID task) {
        return jdbc.sql("""
                SELECT lease_owner AS owner,lease_expires_at>clock_timestamp() AS live
                FROM confirmation_runs WHERE task_id=:task
                AND lease_owner IS NOT NULL FOR UPDATE
                """)
                .param("task", task)
                .query(Lease.class)
                .optional()
                .orElseThrow(DispatchRepository::conflict);
    }

    public void acquire(UUID task, UUID owner, int version) {
        require(jdbc.sql("""
                UPDATE confirmation_runs SET lease_owner=:owner,lease_expires_at=clock_timestamp()+interval '10 seconds',
                    approval_lease=(:version=2)
                WHERE task_id=:task AND ((:version=1 AND event_id IS NULL) OR (:version=2 AND event_id IS NOT NULL))
                AND (lease_owner IS NULL OR lease_expires_at<=clock_timestamp())
                """)
                        .param("task", task)
                        .param("owner", owner)
                        .param("version", version)
                        .update()
                == 1);
    }

    public OffsetDateTime publish(UUID task, UUID owner, List<Evidence> starts, long timeoutMillis) {
        require(!starts.isEmpty());
        var deadline = jdbc.sql("""
                UPDATE confirmation_runs SET lease_expires_at=clock_timestamp()
                    + :millis * interval '1 millisecond' + interval '10 seconds'
                WHERE task_id=:task AND lease_owner=:owner AND lease_expires_at>clock_timestamp()
                RETURNING lease_expires_at - interval '10 seconds'
                """)
                .param("task", task)
                .param("owner", owner)
                .param("millis", timeoutMillis)
                .query(OffsetDateTime.class)
                .optional()
                .orElseThrow(DispatchRepository::conflict);
        for (var e : starts) {
            require(jdbc.sql("""
                    INSERT INTO tool_dispatches(task_id,attempt_id,start_event_id,authorization_version,
                        agent_id,request_digest,deadline_at,status)
                    VALUES (:task,:attempt,:start,:version,:agent,:digest,:deadline,'PENDING')
                    """)
                            .param("task", task)
                            .param("attempt", e.attemptId())
                            .param("start", e.id())
                            .param("version", e.authorizationVersion())
                            .param("agent", e.agentId())
                            .param("digest", digest(e))
                            .param("deadline", deadline)
                            .update()
                    == 1);
        }
        return deadline;
    }

    private static String digest(Evidence e) {
        return e.input().getOrDefault("requestDigest", e.input().get("roleDigest"));
    }

    private record Row(
            UUID attemptId,
            UUID startEventId,
            int authorizationVersion,
            String agentId,
            String requestDigest,
            String status) {}

    // Check both directions, including completed attempts from earlier rounds.
    public List<Evidence> pending(UUID task, List<Evidence> events) {
        var rows = new HashMap<UUID, Row>();
        for (var row : jdbc.sql("""
                SELECT attempt_id,start_event_id,authorization_version,agent_id,request_digest,status
                FROM tool_dispatches WHERE task_id=:task FOR UPDATE
                """).param("task", task).query(Row.class).list()) rows.put(row.attemptId(), row);
        var terminals = new HashMap<UUID, String>();
        var pending = new ArrayList<Evidence>();
        for (var e : events)
            if (e.eventType() == RETURN
                    || e.eventType() == FAILURE
                    || e.eventType() == EXEC_REQ
                    || e.eventType() == DECISION && e.action().equals("PLAN")) terminals.put(e.attemptId(), status(e));
        for (var e : events) {
            if (digest(e) == null || e.eventType() != ACCEPT && e.eventType() != RETRY) continue;
            var row = rows.remove(e.attemptId());
            require(row != null
                    && row.startEventId().equals(e.id())
                    && row.agentId().equals(e.agentId())
                    && row.authorizationVersion() == e.authorizationVersion()
                    && row.requestDigest().equals(digest(e))
                    && row.status().equals(terminals.getOrDefault(e.attemptId(), "PENDING")));
            if (row.status().equals("PENDING")) pending.add(e);
        }
        require(rows.isEmpty() && !pending.isEmpty() && events.getLast() == pending.getLast());
        return List.copyOf(pending);
    }

    private static String status(Evidence result) {
        if (result.eventType() == RETURN || result.eventType() == DECISION || result.eventType() == EXEC_REQ)
            return "COMPLETED";
        require(result.eventType() == FAILURE);
        return "RESULT_UNKNOWN".equals(result.output().get("error")) ? "UNKNOWN" : "FAILED";
    }

    public void finish(Evidence start, Evidence result, EvidenceRecorder writer) {
        require(start.attemptId().equals(result.attemptId()));
        require(jdbc.sql("""
                UPDATE tool_dispatches SET status=:status,finished_at=clock_timestamp()
                WHERE task_id=:task AND attempt_id=:attempt AND start_event_id=:start AND status='PENDING'
                """)
                        .param("task", start.taskId())
                        .param("attempt", start.attemptId())
                        .param("start", start.id())
                        .param("status", status(result))
                        .update()
                == 1);
        if (result.eventType() == FAILURE
                && start.eventType() == ACCEPT
                && Set.of("SEARCH", "LOOKUP").contains(start.action())) writer.failedDispatch(start);
    }

    public void release(UUID task, UUID owner) {
        clearLease(task, owner, false);
    }

    private void clearLease(UUID task, UUID owner, boolean revoked) {
        require(jdbc.sql("""
                UPDATE confirmation_runs SET lease_owner=NULL, lease_expires_at=NULL, approval_lease=false
                WHERE task_id=:task AND lease_owner=:owner AND (:revoked OR lease_expires_at>clock_timestamp())
                """)
                        .param("task", task)
                        .param("owner", owner)
                        .param("revoked", revoked)
                        .update()
                == 1);
    }

    public void cancel(UUID task, List<Evidence> events) {
        var lease = lease(task);
        var expected = pending(task, events);
        require(jdbc.sql("""
                UPDATE tool_dispatches SET status='CANCELLED',finished_at=clock_timestamp()
                WHERE task_id=:task AND status='PENDING'
                """).param("task", task).update() == expected.size());
        clearLease(task, lease.owner(), true);
    }

    public void discard(AgentTraceContext context, String digest) {
        require(jdbc.sql("""
                UPDATE tool_dispatches SET discarded_digest=:digest,discarded_at=clock_timestamp(),discard_reason='REVOKED'
                WHERE task_id=:task AND attempt_id=:attempt AND start_event_id=:start
                AND status='CANCELLED' AND discarded_at IS NULL
                """)
                        .param("task", context.taskId())
                        .param("attempt", context.attemptId())
                        .param("start", context.currentEventId())
                        .param("digest", digest)
                        .update()
                == 1);
    }
}
