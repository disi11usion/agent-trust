package com.agenttrust.recovery;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.gateway.ExecutionCheck.Phase.*;
import static com.agenttrust.recovery.CrashPoint.*;
import static com.agenttrust.task.TaskStatus.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.procurement.*;
import com.agenttrust.trace.TraceReconstructor;
import com.agenttrust.trace.TraceReport;
import com.agenttrust.trace.TraceService;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

record DispatchInspection(ApplicationContext app, JdbcClient jdbc, LedgerRepository ledger) {
    void verify(
            UUID task,
            UUID event,
            String hash,
            CrashPoint point,
            TraceService.History history,
            com.agenttrust.task.TaskStatus status) {
        assertThat(status).isEqualTo(com.agenttrust.task.TaskStatus.AUTHORIZED);
        assertThat(history.events().getFirst().historyHash()).isEqualTo(hash);
        assertThat(history.events().getFirst().id()).isEqualTo(event);
        assertThat(history.events()).hasSize(point == RETRY_COMMITTED || point == REPLAN_COMMITTED ? 13 : 9);
        assertThat(history.events())
                .filteredOn(e -> e.eventType() == ACCEPT && e.action().equals("SEARCH"))
                .extracting(Evidence::agentId)
                .containsExactlyElementsOf(
                        point == REPLAN_COMMITTED
                                ? java.util.List.of("SearchAgent-A", "SearchAgent-A", "SearchAgent-B")
                                : java.util.List.of("SearchAgent-A", "SearchAgent-B"));
        var tail = history.events().getLast();
        assertThat(tail.eventType()).isEqualTo(point == RETRY_COMMITTED ? RETRY : ACCEPT);
        assertThat(jdbc.sql("SELECT count(*) FROM tool_dispatches WHERE task_id=:id AND status='PENDING'")
                        .param("id", task)
                        .query(Integer.class)
                        .single())
                .isEqualTo(point == RETRY_COMMITTED ? 1 : 2);
        var report = app.getBean(TraceReconstructor.class)
                .reconstruct(
                        app.getBean(ProcurementDomain.class),
                        task,
                        tail.id(),
                        history.events(),
                        history.dependencies());
        assertThat(report.integrity().trusted()).isTrue();
        assertThat(report.evidenceSnapshot()).isEqualTo(tail.historyHash());
        assertThat(report.reconstructionStatus()).isEqualTo(TraceReport.Status.PARTIAL);
        assertThat(report.missingEvidence()).containsExactly("EXEC_REQ");
        assertThat(history.decisions()).isEmpty();
        assertThat(ledger.orders(task)).isEmpty();
        assertThat(ledger.payments(task)).isEmpty();
    }

    void lost(
            UUID task,
            CrashPoint point,
            TraceService.History history,
            java.util.List<com.agenttrust.trace.CallHistory.Attempt> attempts,
            String owner,
            String hash) {
        boolean cancelled = point == CANCEL_COMMITTED || point == DISCARD_COMMITTED;
        assertThat(jdbc.sql("""
                SELECT count(*) FROM tool_dispatches WHERE task_id=:task AND discarded_at IS NOT NULL
                  AND discard_reason='REVOKED' AND discarded_digest IS NOT NULL
                """).param("task", task).query(Integer.class).single())
                .isEqualTo(point == DISCARD_COMMITTED ? 2 : 0);
        boolean failed = point == FAILURE_COMMITTED;
        assertThat(history.events().getFirst().historyHash()).isEqualTo(hash);
        assertThat(history.events()).hasSize(cancelled ? 10 : failed ? 15 : 13);
        assertThat(history.events().getLast().eventType()).isEqualTo(cancelled ? REVOKE : failed ? FAILURE : RETRY);
        assertThat(app.getBean(com.agenttrust.task.TaskRepository.class)
                        .owned(task, owner)
                        .status()
                        .name())
                .isEqualTo(cancelled ? "CANCELLED" : failed ? "FAILED" : "AUTHORIZED");
        assertThat(attempts)
                .filteredOn(a -> "SEARCH".equals(a.action()))
                .hasSize(cancelled ? 2 : 4)
                .allMatch(a -> "UNKNOWN".equals(a.toolStatus()));
        assertThat(jdbc.sql("SELECT status FROM tool_dispatches WHERE task_id=:task")
                        .param("task", task)
                        .query(String.class)
                        .list())
                .containsExactlyInAnyOrderElementsOf(
                        cancelled
                                ? java.util.List.of("CANCELLED", "CANCELLED")
                                : failed
                                        ? java.util.List.of("UNKNOWN", "UNKNOWN", "UNKNOWN", "UNKNOWN")
                                        : java.util.List.of("UNKNOWN", "UNKNOWN", "PENDING", "PENDING"));
        assertThat(history.decisions()).isEmpty();
        assertThat(ledger.orders(task)).isEmpty();
        assertThat(ledger.payments(task)).isEmpty();
    }
}
