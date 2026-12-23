package com.agenttrust.recovery;

import static org.assertj.core.api.Assertions.*;

import com.agenttrust.AgentTrustApplication;
import com.agenttrust.domain.RulesVersion;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.gateway.*;
import com.agenttrust.procurement.*;
import com.agenttrust.trace.*;
import com.agenttrust.workflow.*;
import java.nio.file.*;
import java.security.KeyPairGenerator;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Two JVMs share only the test database, an ephemeral signing identity and request identifiers. */
class PolicyUpgradeTest {
    @Test
    void restartWithStricterRules(@TempDir Path work) throws Exception {
        var pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Files.write(work.resolve("platform.pk8"), pair.getPrivate().getEncoded());
        Files.write(work.resolve("platform.pub"), pair.getPublic().getEncoded());
        for (var mode : List.of("write", "upgrade")) {
            var log = work.resolve(mode + ".log");
            var process = new ProcessBuilder(
                            Path.of(System.getProperty("java.home"), "bin", "java")
                                    .toString(),
                            "-cp",
                            System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                            PolicyUpgradeTest.class.getName(),
                            work.toString(),
                            mode)
                    .redirectErrorStream(true)
                    .redirectOutput(log.toFile())
                    .start();
            try {
                assertThat(process.waitFor(45, TimeUnit.SECONDS)).isTrue();
                assertThat(process.exitValue()).as(Files.readString(log)).isZero();
            } finally {
                if (process.isAlive()) process.destroyForcibly().waitFor();
            }
        }
    }

    public static void main(String[] args) throws Exception {
        var file = Path.of(args[0], "cases");
        boolean upgrade = args[1].equals("upgrade");
        var app = new SpringApplication(AgentTrustApplication.class);
        if (upgrade)
            app.addInitializers(ctx -> ctx.getBeanFactory().addBeanPostProcessor(new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String name) {
                    if (!(bean instanceof ProcurementDomain)) return bean;
                    return new ProcurementDomain(ctx.getBean(LedgerRepository.class)) {
                        @Override
                        public String rulesVersion() {
                            return "new-test-version";
                        }

                        @Override
                        public List<TraceReport.Finding> checkRequest(Evidence request, Map<String, String> scope) {
                            return List.of(new TraceReport.Finding("NEW_RULE", request.id(), null, null));
                        }
                    };
                }
            }));
        try (var ctx = app.run(
                "--spring.main.web-application-type=none",
                "--agenttrust.keys=" + args[0],
                "--spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test")) {
            assertThat(ctx.getBean(JdbcClient.class)
                            .sql("SELECT current_database()")
                            .query(String.class)
                            .single())
                    .isEqualTo("agent_trust_test");
            if (upgrade) verify(ctx, Files.readAllLines(file));
            else Files.write(file, create(ctx));
        }
    }

    private static List<String> create(ApplicationContext ctx) {
        String user = UUID.randomUUID().toString();
        var service = ctx.getBean(ProcurementService.class);
        var workflow = ctx.getBean(TaskWorkflow.class);
        var paid = service.submit(user, CallJournalTestSupport.PURCHASE).task().id();
        var order = service.confirm(paid, user, 1, "STANDARD");
        var receipt = workflow.execute(order.paymentRequestId(), user).receipt();
        var pending =
                service.submit(user, CallJournalTestSupport.PURCHASE).task().id();
        var pay = service.confirm(pending, user, 1, "STANDARD").paymentRequestId();
        var wait = service.submit(user, "比较两家商户，同款机械键盘，合理就行").task().id();
        var held = service.confirm(wait, user, 1, "STANDARD").eventId();
        var initial =
                service.submit(user, CallJournalTestSupport.PURCHASE).task().id();
        var interrupted =
                service.submit(user, CallJournalTestSupport.PURCHASE).task().id();
        ctx.getBean(TransactionTemplate.class).executeWithoutResult(tx -> {
            service.confirm(interrupted, user, 1, "STANDARD");
            tx.setRollbackOnly();
        });
        return List.of(
                user,
                paid.toString(),
                order.paymentRequestId().toString(),
                receipt,
                pending.toString(),
                pay.toString(),
                wait.toString(),
                held.toString(),
                initial.toString(),
                interrupted.toString());
    }

    private static void verify(ApplicationContext ctx, List<String> data) {
        var user = data.getFirst();
        var service = ctx.getBean(ProcurementService.class);
        var workflow = ctx.getBean(TaskWorkflow.class);
        var traces = ctx.getBean(TraceService.class);
        var recovery = ctx.getBean(ConfirmationRecovery.class);
        var paid = UUID.fromString(data.get(1));
        var payment = UUID.fromString(data.get(2));
        var pending = UUID.fromString(data.get(4));
        var wait = UUID.fromString(data.get(6));
        var held = UUID.fromString(data.get(7));
        var initial = UUID.fromString(data.get(8));
        var interrupted = UUID.fromString(data.get(9));
        var ids = List.of(paid, pending, wait, initial, interrupted);
        var before = ids.stream().map(id -> traces.history(id, user)).toList();
        var report = traces.review(payment, user);
        assertThat(report.rules().status()).isEqualTo(RulesVersion.Status.CHANGED);
        assertThat(report.recordedDecision().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(report.historicalAssessment().decision()).isEqualTo(Verdict.DENY);
        assertThat(report.execution().status()).isEqualTo(ExecutionCheck.Phase.COMMITTED);
        assertThat(workflow.execute(payment, user).receipt()).isEqualTo(data.get(3));
        assertThat(recovery.recover(paid, user, 1, "STANDARD", service).paymentRequestId())
                .isEqualTo(payment);
        changed(() -> workflow.execute(UUID.fromString(data.get(5)), user));
        changed(() -> service.approve(
                wait, user, 2, held, traces.review(held, user).report().requestHash()));
        changed(() -> service.confirm(initial, user, 1, "STANDARD"));
        changed(() -> recovery.recover(interrupted, user, 1, "STANDARD", service));
        assertThat(ids.stream().map(id -> traces.history(id, user)).toList()).isEqualTo(before);
        assertThat(ctx.getBean(LedgerRepository.class).payments(pending)).isEmpty();
        workflow.revoke(wait, user, 1);
        workflow.revoke(pending, user, 1);
    }

    private static void changed(Runnable command) {
        assertThatThrownBy(command::run).isInstanceOfSatisfying(ResponseStatusException.class, e -> {
            assertThat(e.getStatusCode().value()).isEqualTo(409);
            assertThat(e.getReason()).isEqualTo("RULES_CHANGED");
        });
    }
}
