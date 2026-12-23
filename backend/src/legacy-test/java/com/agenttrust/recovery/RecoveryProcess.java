package com.agenttrust.recovery;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.recovery.CrashPoint.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenttrust.AgentTrustApplication;
import com.agenttrust.procurement.*;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.trace.TraceService;
import com.agenttrust.workflow.ConfirmationRecovery;
import com.agenttrust.workflow.TaskWorkflow;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

final class RecoveryProcess {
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
            var experiment = new RecoveryInspection(context, args[2]);
            experiment.checkConnection(inspect);
            var target = work.resolve("target");
            if (crash) {
                crash(context, args[2], point, target);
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
            } else if (mode.equals("retry") && !point.payment()) {
                var service = context.getBean(ProcurementService.class);
                var recovery = context.getBean(ConfirmationRecovery.class);
                if (point == CANCEL_COMMITTED || point == DISCARD_COMMITTED) {
                    org.assertj.core.api.Assertions.assertThatThrownBy(
                                    () -> recovery.recover(task, args[2], 1, point.scenario(), service))
                            .hasMessageContaining("REVOKED");
                    assertThat(context.getBean(LedgerRepository.class).orders(task))
                            .isEmpty();
                    assertThat(context.getBean(LedgerRepository.class).payments(task))
                            .isEmpty();
                    return;
                }
                if (point != AUTHORIZED && point != ORDER_AFTER_COMMIT && point != FAILURE_COMMITTED)
                    expire(context, task);
                var first = recovery.recover(task, args[2], 1, point.scenario(), service);
                assertThat(first.replay()).isEqualTo(point == ORDER_AFTER_COMMIT || point == FAILURE_COMMITTED);
                var second = recovery.recover(task, args[2], 1, point.scenario(), service);
                assertThat(second.replay()).isTrue();
                assertThat(second.eventId()).isEqualTo(first.eventId());
                if (point == RETRY_COMMITTED || point == UNKNOWN_COMMITTED || point == FAILURE_COMMITTED) {
                    assertThat(second.paymentRequestId()).isNull();
                    assertThat(context.getBean(com.agenttrust.task.TaskRepository.class)
                                    .owned(task, args[2])
                                    .status()
                                    .name())
                            .isEqualTo("FAILED");
                    assertThat(context.getBean(LedgerRepository.class).orders(task))
                            .isEmpty();
                    assertThat(context.getBean(LedgerRepository.class).payments(task))
                            .isEmpty();
                    return;
                }
                assertThat(second.paymentRequestId()).isNotNull().isEqualTo(first.paymentRequestId());
                var ledger = context.getBean(LedgerRepository.class);
                assertThat(ledger.orders(task)).hasSize(1);
                assertThat(ledger.payments(task)).isEmpty();
                assertThat(context.getBean(TraceService.class)
                                .review(first.eventId(), args[2])
                                .execution()
                                .status()
                                .name())
                        .isEqualTo("COMMITTED");
                System.out.printf("RECOVERY-21 %s replay=%s orders=1 payments=0%n", point, first.replay());
            } else if (mode.equals("retry")) experiment.retry(task, event, point == AFTER_COMMIT);
            else throw new IllegalArgumentException(mode);
        }
    }

    private static void crash(ApplicationContext app, String owner, CrashPoint point, Path target) throws IOException {
        var workflow = app.getBean(TaskWorkflow.class);
        var traces = app.getBean(TraceService.class);
        var service = app.getBean(ProcurementService.class);
        var task = service.submit(owner, "比较两家商户，购买最低价的同款机械键盘，预算500元").task().id();
        if (point.payment()) service.confirm(task, owner, 1, Scenario.STANDARD);
        // Pin only the last committed checkpoint. No report or uncommitted data is passed to the reader.
        var last = traces.history(task, owner).events().getLast();
        assertThat(last.eventType()).isEqualTo(point.payment() ? EXEC_REQ : ROOT);
        Files.write(target, List.of(task.toString(), last.id().toString(), last.historyHash()));
        if (point.payment()) {
            workflow.execute(last.id(), owner);
        } else if (point == UNKNOWN_COMMITTED || point == CANCEL_COMMITTED || point == FAILURE_COMMITTED) {
            for (int i = 0; i < (point == FAILURE_COMMITTED ? 2 : 1); i++) {
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> CrashCatalog.run(service, task, owner, () -> {
                            throw new AssertionError("lost");
                        }))
                        .hasMessage("lost");
                if (point != CANCEL_COMMITTED) expire(app, task);
            }
            if (point == CANCEL_COMMITTED) workflow.revoke(task, owner, 1);
            else service.confirm(task, owner, 1, point.scenario());
        } else if (point == DISCARD_COMMITTED) {
            CrashCatalog.revokeWhileSearching(service, task, owner, () -> workflow.revoke(task, owner, 1));
            point.hit(DISCARD_COMMITTED);
        } else if (point == IN_TOOL) {
            CrashCatalog.run(service, task, owner, () -> point.hit(IN_TOOL));
        } else {
            service.confirm(task, owner, 1, point.scenario());
        }
    }

    private static void expire(ApplicationContext app, UUID task) {
        assertThat(app.getBean(org.springframework.jdbc.core.simple.JdbcClient.class)
                        .sql(
                                "UPDATE confirmation_runs SET lease_expires_at=clock_timestamp() WHERE task_id=:id AND lease_owner IS NOT NULL")
                        .param("id", task)
                        .update())
                .isOne();
    }
}
