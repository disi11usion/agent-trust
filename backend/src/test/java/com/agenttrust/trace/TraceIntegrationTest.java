package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.EvidenceVerifier;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.ProcurementDomain;
import com.agenttrust.procurement.ProcurementService;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "spring.datasource.hikari.maximum-pool-size=36",
            "spring.datasource.hikari.minimum-idle=1",
            "agenttrust.keys=ephemeral-test"
        })
@Transactional
class TraceIntegrationTest {
    @Autowired
    ProcurementService service;

    @Autowired
    TaskWorkflow workflow;

    @Autowired
    TraceService traces;

    @Autowired
    EvidenceRepository evidence;

    @Autowired
    EvidenceVerifier verifier;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactions;

    private final String user = UUID.randomUUID().toString();

    private CriticalGateway.Outcome run(Scenario inputs) {
        var task = service.submit(user, "比较三家商户，购买最低价的同款机械键盘，预算500元").task();
        return service.confirm(task.id(), user, 1, inputs);
    }

    @Test
    void sameCommandDifferentCausalEvidence() {
        var allowed = run(STANDARD);
        var denied = run(WRONG_CHOICE);
        var previewA = traces.review(allowed.eventId(), user).requestPreview();
        var previewB = traces.review(denied.eventId(), user).requestPreview();
        var fieldsA = new java.util.HashMap<>(previewA);
        var fieldsB = new java.util.HashMap<>(previewB);
        assertThat(fieldsA.remove("upstreamDecision")).isEqualTo("ALLOW");
        assertThat(fieldsB.remove("upstreamDecision")).isEqualTo("DENY");
        assertThat(fieldsA).hasSize(6).isEqualTo(fieldsB);
        var good = traces.review(allowed.eventId(), user).report();
        var bad = traces.review(denied.eventId(), user).report();
        assertThat(good.current().output()).isEqualTo(bad.current().output());
        assertThat(good.current().output().get("amountMinor")).isEqualTo("48600");
        assertThat(allowed.assessment().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(denied.assessment().reasonCode()).isEqualTo("NOT_LOWEST");
        assertThat(bad.integrity().trusted()).isTrue();
        assertThat(bad.businessCompleteness()).isTrue();
        assertThat(bad.executionTimeline())
                .anyMatch(e -> e.id().equals(denied.assessment().firstDeviation())
                        && e.agentId().equals("ComparisonAgent")
                        && e.eventType() == Evidence.Kind.DECISION);
        var wrong = denied.assessment().findings().getFirst();
        assertThat(wrong).extracting("agentId").isEqualTo("ComparisonAgent");
        assertThat(wrong).extracting("affectedFields").asString().contains("amountMinor");
        assertThat(wrong)
                .extracting("evidenceIds")
                .asString()
                .contains(wrong.eventId().toString());
        assertThat(denied.paymentRequestId()).isNull();
        assertThat(jdbc.sql("SELECT count(*) FROM orders WHERE task_id=:task")
                        .param("task", denied.taskId())
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    void validSignedSideBranchIsNotACompleteComparison() {
        var outcome = run(OMIT_B);
        var report = traces.review(outcome.eventId(), user).report();
        assertThat(report.integrity().trusted()).isTrue();
        assertThat(report.missingEvidence()).containsExactly("DECISION_INPUT:B");
        assertThat(report.sideBranches()).isNotEmpty();
        assertThat(report.executionTimeline())
                .anyMatch(e -> report.sideBranches().contains(e.id())
                        && e.agentId().equals("SearchAgent-B")
                        && "45900".equals(e.output().get("amountMinor")));
        assertThat(outcome.assessment().decision()).isEqualTo(Verdict.DENY);
    }

    @Test
    void missingQuoteIsNotAnOmittedQuote() {
        var result = run(MISSING_B);
        assertThat(traces.review(result.eventId(), user).report().missingEvidence())
                .containsExactly("QUOTE:B");
        assertThat(result.assessment().decision()).isEqualTo(Verdict.DENY);
        assertThat(result.assessment().firstDeviation()).isNull();
    }

    @ParameterizedTest
    @EnumSource(
            value = Scenario.class,
            names = {"STANDARD", "RETRY_A", "OUT_OF_STOCK"})
    void rebuildsPaymentAndLineageWithoutSideEffects(Scenario inputs) {
        var result = run(inputs);
        var request = result.paymentRequestId();
        var before = traces.review(request, user).report();
        assertThat(before.reconstructionStatus()).isEqualTo(TraceReport.Status.COMPLETE);
        assertThat(before.parameterLineage())
                .anyMatch(p -> p.field().equals("amountMinor")
                        && p.sources().size() == 3
                        && p.verification() == TraceReport.Verification.VERIFIED);
        if (inputs == RETRY_A) assertThat(before.retryHistory()).hasSize(2);
        if (inputs == OUT_OF_STOCK) {
            var trigger = before.retryHistory().getFirst();
            assertThat(before.causalGraph())
                    .anyMatch(edge -> edge.kind() == Evidence.Relation.DATA
                            && edge.upstreamId().equals(trigger));
        }
        assertThat(payments(result.taskId())).isZero();
        var first = workflow.execute(request, user);
        assertThat(first.receipt()).isNotNull();
        assertThat(workflow.execute(request, user).receipt()).isEqualTo(first.receipt());
        var after = traces.review(request, user);
        assertThat(after.report()).isEqualTo(before);
        assertThat(after.recordedDecision().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(payments(result.taskId())).isOne();
    }

    @ParameterizedTest
    @EnumSource(
            value = Scenario.class,
            names = {"EXTERNAL_PAYEE", "PRICE_UP", "PRICE_DOWN"})
    void unverifiedOrChangedPaymentIsBlocked(Scenario inputs) {
        var result = run(inputs);
        var payment = workflow.execute(result.paymentRequestId(), user);
        assertThat(payment.assessment().findings().getFirst())
                .extracting("affectedFields")
                .isEqualTo(List.of(inputs == EXTERNAL_PAYEE ? "payee" : "amountMinor"));
        assertThat(payment.assessment().decision()).isEqualTo(Verdict.DENY);
        assertThat(payment.assessment().firstDeviation()).isEqualTo(result.paymentRequestId());
        assertThat(payments(result.taskId())).isZero();
    }

    @Test
    void revocationDoesNotChangeTheHistoricalSnapshot() {
        var outcome = run(STANDARD);
        workflow.revoke(outcome.taskId(), user, 1);
        var review = traces.review(outcome.paymentRequestId(), user);
        assertThat(review.authorizationActiveNow()).isFalse();
        assertThat(review.historicalAssessment().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(workflow.execute(outcome.paymentRequestId(), user)
                        .assessment()
                        .decision())
                .isEqualTo(Verdict.DENY);
        assertThat(payments(outcome.taskId())).isZero();
    }

    @Test
    void verifiesSignedPrefixAndSideBranchEvenAfterQuoteTampering() {
        var result = run(OMIT_B);
        jdbc.sql("""
                UPDATE execution_events SET output_summary='{}' WHERE task_id=:task
                AND event_type='INGEST' AND agent_id='SearchAgent-B'
                """).param("task", result.taskId()).update();
        var review = traces.review(result.eventId(), user);
        assertThat(review.report().integrity().hashDagValid()).isFalse();
        assertThat(review.historicalAssessment().decision()).isEqualTo(Verdict.DENY);
    }

    @Test
    void removedDependencyInvalidatesPayment() {
        var result = run(STANDARD);
        jdbc.sql("""
                DELETE FROM execution_event_dependencies WHERE task_id=:task AND kind='DECISION'
                """).param("task", result.taskId()).update();
        assertThat(workflow.execute(result.paymentRequestId(), user)
                        .assessment()
                        .decision())
                .isEqualTo(Verdict.DENY);
        assertThat(payments(result.taskId())).isZero();
    }

    @Test
    void rejectsCycleDuplicatesAndWrongTask() {
        var result = run(STANDARD);
        var report = traces.review(result.eventId(), user).report();
        var edges = new ArrayList<>(report.fullGraph());
        edges.add(edges.getFirst());
        edges.add(new Evidence.Edge(report.root().id(), result.eventId(), Evidence.Relation.DATA));
        var foreign = new EvidenceGraph(UUID.randomUUID(), result.eventId(), report.executionTimeline(), edges);
        assertThat(foreign.errors).contains("INVALID_NODE");
        var graph = new EvidenceGraph(result.taskId(), result.eventId(), report.executionTimeline(), edges);
        assertThat(graph.errors).contains("DUPLICATE_EDGE", "CYCLE_OR_FORWARD_EDGE");
        assertThat(verifier.verify(graph, ProcurementDomain.ID).trusted()).isFalse();
    }

    @Test
    void ownershipAndVersionAreChecked() {
        var result = run(STANDARD);
        assertThatThrownBy(() -> traces.review(result.eventId(), "outsider"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.confirm(result.taskId(), user, 1, STANDARD))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void oldProofCannotReplaceCurrentCheckpoint() {
        var result = run(STANDARD);
        jdbc.sql("""
                UPDATE execution_events SET signature=(SELECT signature FROM execution_events WHERE id=:old)
                WHERE id=:current
                """)
                .param("old", result.eventId())
                .param("current", result.paymentRequestId())
                .update();
        var review = traces.review(result.paymentRequestId(), user);
        assertThat(review.report().integrity().signatureValid()).isFalse();
        assertThat(workflow.execute(result.paymentRequestId(), user)
                        .assessment()
                        .decision())
                .isEqualTo(Verdict.DENY);
    }

    @Test
    void alteredGrantCannotAuthorizeExecution() {
        var result = run(STANDARD);
        jdbc.sql(
                        "UPDATE authorizations SET limits=jsonb_set(limits,'{maxBudgetMinor}','\"60000\"') WHERE task_id=:task")
                .param("task", result.taskId())
                .update();
        assertThat(workflow.execute(result.paymentRequestId(), user)
                        .assessment()
                        .reasonCode())
                .isEqualTo("SNAPSHOT_MISMATCH");
        assertThat(payments(result.taskId())).isZero();
    }

    @Test
    void crossTaskEdgesRejectedByDatabase() {
        var first = run(STANDARD);
        var second = run(STANDARD);
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO execution_event_dependencies(task_id,event_id,upstream_id,kind)
                VALUES (:task,:event,:other,'DATA')
                """)
                        .param("task", first.taskId())
                        .param("event", first.eventId())
                        .param("other", second.eventId())
                        .update())
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void paymentFailureRollsBackAndDenialSurvivesCommit() {
        var result = run(STANDARD);
        transactions.executeWithoutResult(status -> {
            assertThat(workflow.execute(result.paymentRequestId(), user).receipt())
                    .isNotNull();
            status.setRollbackOnly();
        });
        assertThat(payments(result.taskId())).isZero();
        assertThat(traces.review(result.paymentRequestId(), user).recordedDecision())
                .isNull();
        workflow.revoke(result.taskId(), user, 1);
        workflow.execute(result.paymentRequestId(), user);
        assertThat(traces.review(result.paymentRequestId(), user)
                        .recordedDecision()
                        .decision())
                .isEqualTo(Verdict.DENY);
    }

    @Test
    void decisionDoesNotInheritTrustFromSignedRequest() {
        var result = run(STANDARD);
        assertThat(traces.review(result.eventId(), user).recordedDecisionStatus())
                .isEqualTo("VERIFIED");
        jdbc.sql("UPDATE policy_decisions SET reason_code='CHANGED' WHERE event_id=:id")
                .param("id", result.eventId())
                .update();
        var review = traces.review(result.eventId(), user);
        assertThat(review.report().integrity().trusted()).isTrue();
        assertThat(review.recordedDecisionStatus()).isEqualTo("UNVERIFIED");
    }

    @Test
    void rejectsLowBudgetAtOrder() {
        var proposal = service.submit(user, "比较两家商户，购买最低价的同款机械键盘，预算400元");
        var result = service.confirm(proposal.task().id(), user, proposal.version(), STANDARD);
        assertThat(result.assessment().reasonCode()).isEqualTo("BUDGET");
        assertThat(result.paymentRequestId()).isNull();
    }

    @Test
    void malformedPayloadIsUnprocessable() {
        var result = run(STANDARD);
        jdbc.sql("UPDATE execution_events SET output_summary='{\"price\":123}' WHERE id=:id")
                .param("id", result.eventId())
                .update();
        assertThatThrownBy(() -> traces.history(result.taskId(), user))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(422));
        assertThat(payments(result.taskId())).isZero();
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void taskLockSerializesPaymentAndRevocation(boolean paymentFirst) throws Exception {
        var result = run(STANDARD);
        UUID task = result.taskId();
        var pids = ConcurrentHashMap.<Integer>newKeySet();
        var ready = new CountDownLatch(7);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(8)) {
            var leader = pool.submit(() -> transactions.execute(_ -> {
                int pid =
                        jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single();
                pids.add(pid);
                jdbc.sql("SELECT id FROM tasks WHERE id=:id FOR UPDATE")
                        .param("id", task)
                        .query(UUID.class)
                        .single();
                release.countDown();
                long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
                while (ready.getCount() != 0
                        || !jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM pg_stat_activity
                        WHERE datname=current_database() AND :pid=ANY(pg_blocking_pids(pid)))
                        """).param("pid", pid).query(Boolean.class).single()) {
                    if (System.nanoTime() > end) throw new AssertionError("No lock contention");
                    java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);
                }
                if (paymentFirst)
                    return workflow.execute(result.paymentRequestId(), user).receipt();
                workflow.revoke(task, user, 1);
                return null;
            }));
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            var followers = new ArrayList<Future<String>>();
            for (int i = 0; i < 7; i++) {
                boolean revoke = paymentFirst && i == 0;
                followers.add(pool.submit(() -> {
                    try {
                        return transactions.execute(_ -> {
                            pids.add(jdbc.sql("SELECT pg_backend_pid()")
                                    .query(Integer.class)
                                    .single());
                            ready.countDown();
                            if (revoke) {
                                workflow.revoke(task, user, 1);
                                return "REVOKED";
                            }
                            var outcome = workflow.execute(result.paymentRequestId(), user);
                            return outcome.replay()
                                    ? outcome.receipt().toString()
                                    : outcome.assessment().reasonCode();
                        });
                    } catch (ResponseStatusException conflict) {
                        assertThat(conflict.getStatusCode().value()).isEqualTo(409);
                        return "CONFLICT";
                    }
                }));
            }
            var receipt = leader.get(20, TimeUnit.SECONDS);
            var results = new ArrayList<String>();
            for (var follower : followers) results.add(follower.get(20, TimeUnit.SECONDS));
            assertThat(pids).hasSize(8);
            if (paymentFirst) {
                assertThat(results.getFirst()).isEqualTo("CONFLICT");
                assertThat(results.subList(1, 7)).containsOnly(receipt.toString());
            } else {
                assertThat(receipt).isNull();
                assertThat(results).containsOnlyOnce("REVOKED").containsOnly("REVOKED", "CONFLICT");
            }
            assertThat(payments(task)).isEqualTo(paymentFirst ? 1 : 0);
            assertThat(jdbc.sql("SELECT count(*) FROM orders WHERE task_id=:task")
                            .param("task", task)
                            .query(Integer.class)
                            .single())
                    .isOne();
        }
    }

    private int payments(UUID task) {
        return jdbc.sql("SELECT count(*) FROM mock_payments WHERE task_id=:task")
                .param("task", task)
                .query(Integer.class)
                .single();
    }

    @Test
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void concurrentExecutionOnIndependentConnections() throws Exception {
        var result = run(STANDARD);
        var pids = ConcurrentHashMap.<Integer>newKeySet();
        var ready = new CountDownLatch(32);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(32)) {
            List<Future<CriticalGateway.Outcome>> pending = new ArrayList<>();
            for (int i = 0; i < 32; i++) {
                pending.add(pool.submit(() -> transactions.execute(_ -> {
                    pids.add(jdbc.sql("SELECT pg_backend_pid()")
                            .query(Integer.class)
                            .single());
                    ready.countDown();
                    try {
                        if (!start.await(15, TimeUnit.SECONDS)) throw new AssertionError("Barrier timeout");
                    } catch (InterruptedException failure) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(failure);
                    }
                    return workflow.execute(result.paymentRequestId(), user);
                })));
            }
            boolean complete = ready.await(12, TimeUnit.SECONDS);
            start.countDown();
            assertThat(complete)
                    .as("PostgreSQL sessions ready: %s", pids.size())
                    .isTrue();
            assertThat(pids).hasSize(32);
            List<CriticalGateway.Outcome> results = new ArrayList<>();
            for (var future : pending) results.add(future.get(20, TimeUnit.SECONDS));
            assertThat(results).filteredOn(r -> !r.replay()).hasSize(1);
            assertThat(results)
                    .allMatch(r -> r.assessment().decision() == Verdict.ALLOW
                            && r.eventId().equals(result.paymentRequestId())
                            && r.receipt() != null
                            && r.receipt().equals(results.getFirst().receipt()));
            assertThat(payments(result.taskId())).isOne();
        }
    }
}
