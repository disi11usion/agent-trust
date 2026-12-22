package com.agenttrust.recovery;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.gateway.ExecutionCheck.Phase.*;
import static com.agenttrust.recovery.CrashPoint.*;
import static com.agenttrust.task.TaskStatus.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.*;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.trace.CallHistory;
import com.agenttrust.trace.TraceReconstructor;
import com.agenttrust.trace.TraceReport;
import com.agenttrust.trace.TraceService;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Independent checks shared by the public-key reader and the separate replay process. */
final class RecoveryInspection {
    private final ApplicationContext app;
    private final String owner;
    private final TraceService traces;
    private final LedgerRepository ledger;
    private final TaskWorkflow workflow;
    private final JdbcClient jdbc;

    RecoveryInspection(ApplicationContext app, String owner) {
        this.app = app;
        this.owner = owner;
        traces = app.getBean(TraceService.class);
        ledger = app.getBean(LedgerRepository.class);
        workflow = app.getBean(TaskWorkflow.class);
        jdbc = app.getBean(JdbcClient.class);
    }

    void checkConnection(boolean inspect) {
        assertThat(jdbc.sql("SELECT current_database()").query(String.class).single())
                .isEqualTo("agent_trust_test");
        assertThat(jdbc.sql("SHOW transaction_read_only").query(String.class).single())
                .isEqualTo(inspect ? "on" : "off");
    }

    void inspect(UUID task, UUID event, String hash, CrashPoint point) {
        checkConnection(true);
        var attempts = app.getBean(CallHistory.class).calls(task, owner);
        if (point == DISCARD_COMMITTED
                || point == CANCEL_COMMITTED
                || point == FAILURE_COMMITTED
                || point == UNKNOWN_COMMITTED) {
            new DispatchInspection(app, jdbc, ledger)
                    .lost(task, point, traces.history(task, owner), attempts, owner, hash);
            return;
        }
        if (point == CrashPoint.AUTHORIZED) {
            assertThat(attempts).isEmpty();
        } else if (point == ORDER_AFTER_COMMIT) {
            assertThat(attempts).hasSize(6).allMatch(a -> a.status() == CallHistory.Status.COMPLETED);
            var events = traces.history(task, owner).events();
            assertThat(events.getFirst().historyHash()).isEqualTo(hash);
            payment(task, events.getLast().id(), false);
            return;
        } else if (point.payment()) {
            assertThat(attempts).hasSize(6).allMatch(a -> a.status() == CallHistory.Status.COMPLETED);
        } else {
            int extra = point == RETRY_COMMITTED || point == REPLAN_COMMITTED ? 1 : 0;
            assertThat(attempts).hasSize(point == ORDER_BEFORE_COMMIT ? 6 : 3 + extra);
            assertThat(attempts)
                    .filteredOn(a -> "PlannerAgent".equals(a.agentId()))
                    .singleElement()
                    .satisfies(a -> assertThat(a.status()).isEqualTo(CallHistory.Status.COMPLETED));
            assertThat(attempts).filteredOn(a -> "SEARCH".equals(a.action())).hasSize(2 + extra);
            assertThat(attempts)
                    .filteredOn(a -> a.status() == CallHistory.Status.INCOMPLETE)
                    .hasSize(point == ORDER_BEFORE_COMMIT ? 5 : point == RETRY_COMMITTED ? 1 : 2)
                    .allMatch(a -> a.terminalEventId() == null && a.terminalKind() == null);
            if (extra == 1)
                assertThat(attempts)
                        .filteredOn(a -> a.status() == CallHistory.Status.FAILED)
                        .hasSize(1);
            if (point == RETRY_COMMITTED)
                assertThat(attempts)
                        .filteredOn(a -> "RETURNED".equals(a.toolStatus()))
                        .hasSize(1);
        }
        System.out.printf(
                "RECOVERY-20 %s starts=%d incomplete=%d%n",
                point,
                attempts.size(),
                attempts.stream()
                        .filter(a -> a.status() == CallHistory.Status.INCOMPLETE)
                        .count());
        var history = traces.history(task, owner);
        var status = app.getBean(TaskRepository.class).owned(task, owner).status();
        var grants = jdbc.sql("SELECT count(*) FROM authorizations WHERE task_id=:task")
                .param("task", task)
                .query(Integer.class)
                .single();
        assertThat(grants).isEqualTo(point == CrashPoint.AUTHORIZED ? 0 : 1);
        if (!point.payment() && point != CrashPoint.AUTHORIZED) {
            new DispatchInspection(app, jdbc, ledger).verify(task, event, hash, point, history, status);
            return;
        }
        if (!point.payment()) {
            assertThat(status).isEqualTo(PENDING_CONFIRMATION);
            assertThat(history.events()).extracting(Evidence::eventType).containsExactly(ROOT);
            assertThat(history.dependencies()).isEmpty();
            assertThat(history.decisions()).isEmpty();
            assertThat(ledger.orders(task)).isEmpty();
            assertThat(ledger.payments(task)).isEmpty();
            // ROOT is not a public review target. Exercise the same reconstruction engine on the surviving prefix.
            var report = app.getBean(TraceReconstructor.class)
                    .reconstruct(
                            app.getBean(ProcurementDomain.class),
                            task,
                            event,
                            history.events(),
                            history.dependencies());
            assertThat(report.integrity().trusted()).isTrue();
            assertThat(report.evidenceSnapshot()).isEqualTo(hash);
            assertThat(report.reconstructionStatus()).isEqualTo(TraceReport.Status.PARTIAL);
            assertThat(report.missingEvidence()).containsExactlyInAnyOrder("AUTHORIZE", "EXEC_REQ");
            System.out.printf(
                    "RECOVERY-19 %s %s %s events=%d grants=%d payments=0%n",
                    point,
                    status,
                    report.reconstructionStatus(),
                    history.events().size(),
                    grants);
            return;
        }
        boolean committed = point == AFTER_COMMIT;
        assertThat(status).isEqualTo(committed ? COMPLETED : RUNNING);
        var review = payment(task, event, committed);
        assertThat(review.report().evidenceSnapshot()).isEqualTo(hash);
        assertThat(history.events().getLast().eventType()).isEqualTo(committed ? EXEC_RESULT : EXEC_REQ);
        assertThat(history.decisions()).hasSize(committed ? 2 : 1);
        System.out.printf(
                "RECOVERY-19 %s %s %s events=%d grants=%d payments=%d%n",
                point,
                status,
                review.execution().status(),
                history.events().size(),
                grants,
                ledger.payments(task).size());
    }

    private TraceService.Review payment(UUID task, UUID event, boolean committed) {
        var review = traces.review(event, owner);
        assertThat(review.report().taskId()).isEqualTo(task);
        assertThat(review.report().integrity().trusted()).isTrue();
        assertThat(review.report().reconstructionStatus()).isEqualTo(TraceReport.Status.COMPLETE);
        assertThat(review.report().current().action()).isEqualTo("PAY");
        assertThat(review.authorizationActiveNow()).isTrue();
        assertThat(review.historicalAssessment().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(review.recordedDecisionStatus()).isEqualTo(committed ? "VERIFIED" : "ABSENT");
        assertThat(review.execution().fullHistoryVerified()).isTrue();
        assertThat(review.execution().gaps()).isEmpty();
        assertThat(review.execution().status()).isEqualTo(committed ? COMMITTED : PROPOSED);
        assertThat(ledger.orders(task)).hasSize(1);
        var rows = ledger.payments(task);
        if (committed) {
            assertThat(rows).hasSize(1);
            assertThat(review.execution().resource())
                    .isEqualTo(rows.getFirst().id().toString());
            assertThat(review.recordedDecision().decision()).isEqualTo(Verdict.ALLOW);
        } else {
            assertThat(rows).isEmpty();
            assertThat(review.recordedDecision()).isNull();
            assertThat(review.execution().resource()).isNull();
        }
        return review;
    }

    void retry(UUID task, UUID event, boolean committed) {
        var before = payment(task, event, committed);
        var history = traces.history(task, owner);
        var result = workflow.execute(event, owner);
        assertThat(result.eventId()).isEqualTo(event);
        assertThat(result.assessment().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(result.replay()).isEqualTo(committed);
        assertThat(result.receipt()).isNotBlank();
        if (committed) {
            assertThat(result.receipt()).isEqualTo(before.execution().resource());
            assertThat(traces.history(task, owner)).isEqualTo(history);
        }
        var after = payment(task, event, true);
        assertThat(after.report()).isEqualTo(before.report());
        assertThat(after.execution().resource()).isEqualTo(result.receipt());
        System.out.printf("RECOVERY-19 retry replay=%s payments=1%n", result.replay());
    }
}
