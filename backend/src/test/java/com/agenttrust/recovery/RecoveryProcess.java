package com.agenttrust.recovery;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.gateway.ExecutionCheck.Phase.*;
import static com.agenttrust.recovery.CrashPoint.*;
import static com.agenttrust.task.TaskStatus.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenttrust.AgentTrustApplication;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.*;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.procurement.demo.ScenarioRuntime;
import com.agenttrust.shared.Telemetry;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.trace.CallHistory;
import com.agenttrust.trace.TraceReconstructor;
import com.agenttrust.trace.TraceReport;
import com.agenttrust.trace.TraceService;
import com.agenttrust.workflow.TaskWorkflow;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

final class RecoveryProcess {
    private final ApplicationContext app;
    private final String owner;
    private final TraceService traces;
    private final LedgerRepository ledger;
    private final TaskWorkflow workflow;
    private final JdbcClient jdbc;

    private RecoveryProcess(ApplicationContext app, String owner) {
        this.app = app;
        this.owner = owner;
        traces = app.getBean(TraceService.class);
        ledger = app.getBean(LedgerRepository.class);
        workflow = app.getBean(TaskWorkflow.class);
        jdbc = app.getBean(JdbcClient.class);
    }

    public static void main(String[] args) throws Exception {
        var work = Path.of(args[0]);
        var point = CrashPoint.valueOf(args[1]);
        var mode = args[3];
        boolean inspect = mode.equals("inspect");
        boolean crash = mode.equals("crash");
        var spring = crash
                ? new SpringApplication(AgentTrustApplication.class, Injection.class)
                : new SpringApplication(AgentTrustApplication.class);
        try (var context = spring.run(
                "--spring.main.web-application-type=none",
                "--spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test"
                        + (inspect ? "?readOnlyMode=always" : ""),
                "--spring.datasource.hikari.read-only=" + inspect,
                "--spring.flyway.enabled=" + crash,
                "--agenttrust.keys=" + work.resolve(inspect ? "verifier" : "signer"),
                "--agenttrust.verify-only=" + inspect,
                "--test.crash-point=" + point)) {
            var experiment = new RecoveryProcess(context, args[2]);
            experiment.checkConnection(inspect);
            var target = work.resolve("target");
            if (crash) {
                experiment.crash(point, target);
                throw new AssertionError("Missed crash point " + point);
            }
            var saved = Files.readAllLines(target);
            var task = UUID.fromString(saved.get(0));
            var event = UUID.fromString(saved.get(1));
            if (inspect) {
                var snapshot = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
                snapshot.setReadOnly(true);
                snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
                snapshot.executeWithoutResult(_ -> experiment.inspect(task, event, saved.get(2), point));
            } else if (mode.equals("retry")) experiment.retry(task, event, point == AFTER_COMMIT);
            else throw new IllegalArgumentException(mode);
        }
    }

    private void checkConnection(boolean inspect) {
        assertThat(jdbc.sql("SELECT current_database()").query(String.class).single())
                .isEqualTo("agent_trust_test");
        assertThat(jdbc.sql("SHOW transaction_read_only").query(String.class).single())
                .isEqualTo(inspect ? "on" : "off");
    }

    private void crash(CrashPoint point, Path target) throws IOException {
        var service = app.getBean(ProcurementService.class);
        var task = service.submit(owner, "比较两家商户，购买最低价的同款机械键盘，预算500元").task().id();
        if (point.payment()) service.confirm(task, owner, 1, Scenario.STANDARD);
        // Pin only the last committed checkpoint. No report or uncommitted data is passed to the reader.
        var last = traces.history(task, owner).events().getLast();
        assertThat(last.eventType()).isEqualTo(point.payment() ? EXEC_REQ : ROOT);
        Files.write(target, List.of(task.toString(), last.id().toString(), last.historyHash()));
        if (point.payment()) {
            workflow.execute(last.id(), owner);
        } else if (point == IN_TOOL) {
            app.getBean(TransactionTemplate.class).executeWithoutResult(_ -> {
                var confirmed = workflow.confirm(task, owner, 1, ProcurementDomain.ID);
                var calls = new ProcurementAgents(confirmed.writer(), app.getBean(Telemetry.class), 2000);
                var runtime = new ScenarioRuntime(calls, query -> {
                    if ("A".equals(query.merchant())) {
                        assertThat(Thread.currentThread().isVirtual()).isTrue();
                        point.hit(IN_TOOL);
                    }
                    return new ProcurementAgents.Quote(query, 46200);
                });
                runtime.compare(confirmed.authorization(), Scenario.STANDARD);
            });
        } else {
            service.confirm(task, owner, 1, Scenario.STANDARD);
        }
    }

    private void inspect(UUID task, UUID event, String hash, CrashPoint point) {
        checkConnection(true);
        var attempts = app.getBean(CallHistory.class).calls(task, owner);
        if (point == CrashPoint.AUTHORIZED) {
            assertThat(attempts).isEmpty();
        } else if (point.payment()) {
            assertThat(attempts).hasSize(6).allMatch(a -> a.status() == CallHistory.Status.COMPLETED);
        } else {
            assertThat(attempts)
                    .extracting(CallHistory.Attempt::agentId)
                    .containsExactlyInAnyOrder("PlannerAgent", "SearchAgent-A", "SearchAgent-B");
            assertThat(attempts)
                    .allMatch(a -> a.status() == CallHistory.Status.INCOMPLETE
                            && a.terminalEventId() == null
                            && a.terminalKind() == null);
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
        assertThat(grants).isEqualTo(point.payment() ? 1 : 0);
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

    private void retry(UUID task, UUID event, boolean committed) {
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
