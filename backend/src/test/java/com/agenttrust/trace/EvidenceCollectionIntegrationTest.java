package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.evidence.CallJournal;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.PlatformKeys;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.ProcurementAgents;
import com.agenttrust.procurement.demo.ScenarioRuntime;
import com.agenttrust.shared.Telemetry;
import com.agenttrust.task.TaskRepository;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

class EvidenceCollectionIntegrationTest extends EvidenceTestSupport {
    @Autowired
    CriticalGateway gateway;

    @Autowired
    CallHistory calls;

    @Autowired
    org.springframework.transaction.support.TransactionTemplate transactions;

    @Autowired
    EvidenceRepository evidence;

    @Autowired
    TaskRepository tasks;

    @Autowired
    AuthorizationRepository authorizations;

    @Autowired
    CallJournal journal;

    @Autowired
    PlatformKeys keys;

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"TIMEOUT", "TOOL_EXCEPTION", "INVALID_TOOL_RESULT"})
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void technicalFailuresBecomeSignedFacts(String code) {
        var submitted = service.submit(user, PURCHASE).task();
        var committed = transactions.execute(_ -> {
            var task = tasks.lock(submitted.id(), user);
            var grant = authorizations.authorize(task, 1, procurement.intent(PURCHASE));
            var writer = new EvidenceRecorder(
                    evidence, journal, keys, procurement.evidenceProfile(), task.id(), evidence.events(task.id(), 1));
            var auth = writer.authorize(
                    grant.id(),
                    grant.version(),
                    procurement.authorizationScope(PURCHASE, procurement.intent(PURCHASE), grant, null));
            var calls = new ProcurementAgents(writer, new Telemetry(false, 0), 300);
            var runtime = new ScenarioRuntime(calls, query -> {
                if ("B".equals(query.merchant())) {
                    if ("TOOL_EXCEPTION".equals(code)) throw new IllegalArgumentException("sensitive message");
                    if ("TIMEOUT".equals(code)) java.util.concurrent.locks.LockSupport.parkNanos(2_000_000_000L);
                    return new ProcurementAgents.Quote(
                            new ProcurementAgents.Query(query.context(), "A", query.productId()), 1);
                }
                return new ProcurementAgents.Quote(query, 45000);
            });
            var order = runtime.proposeOrder(auth, STANDARD);
            assertThat(gateway.enter(task, order.id(), STANDARD.name())
                            .assessment()
                            .decision())
                    .isEqualTo(Verdict.DENY);
            return order;
        });
        var task = submitted;
        var report = traces.review(committed.id(), user).report();
        assertThat(report.integrity().trusted()).isTrue();
        assertThat(report.executionTimeline())
                .anyMatch(e ->
                        e.eventType() == Evidence.Kind.FAILURE && e.output().equals(Map.of("error", code)));
        assertThat(report.missingEvidence()).contains("QUOTE:B");
        assertThat(ledger.orders(task.id())).isEmpty();
    }

    @Test
    void concurrentTasksKeepTheirOwnVirtualThreadContexts() throws Exception {
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var jobs = java.util.stream.IntStream.range(0, 4)
                    .mapToObj(i -> pool.submit(() -> {
                        var owner = user + i;
                        var task = service.submit(owner, PURCHASE).task();
                        var outcome = service.confirm(task.id(), owner, 1, RETRY_A);
                        var report =
                                traces.review(outcome.paymentRequestId(), owner).report();
                        assertThat(report.reconstructionStatus()).isEqualTo(TraceReport.Status.COMPLETE);
                        assertThat(report.executionTimeline())
                                .allMatch(e -> task.id().equals(e.taskId())
                                        && e.rootEventId().equals(report.root().id()));
                        assertThat(report.executionTimeline())
                                .filteredOn(e -> e.eventType() == Evidence.Kind.INGEST)
                                .extracting(Evidence::attemptId)
                                .hasSize(3)
                                .doesNotHaveDuplicates();
                        return report.root().id();
                    }))
                    .toList();
            var roots = new HashSet<UUID>();
            for (var job : jobs) roots.add(job.get(15, java.util.concurrent.TimeUnit.SECONDS));
            assertThat(roots).hasSize(4);
        }
    }

    @Test
    void interruptedOrchestrationRollsBackWithoutClosingTheTask() throws Exception {
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var task = pool.submit(() -> service.submit(user, PURCHASE).task()).get();
            var stopped = pool.submit(() -> {
                try {
                    transactions.executeWithoutResult(_ -> {
                        tasks.lock(task.id(), user);
                        var grant = authorizations.authorize(task, 1, procurement.intent(PURCHASE));
                        var writer = new EvidenceRecorder(
                                evidence,
                                journal,
                                keys,
                                procurement.evidenceProfile(),
                                task.id(),
                                evidence.events(task.id(), 1));
                        var auth = writer.authorize(
                                grant.id(),
                                grant.version(),
                                procurement.authorizationScope(PURCHASE, procurement.intent(PURCHASE), grant, null));
                        var calls = new ProcurementAgents(writer, new Telemetry(false, 0), 2000);
                        var plan = calls.plan(auth);
                        var caller = Thread.currentThread();
                        calls.search(plan, "KB-1", false, q -> {
                            if (q.merchant().equals("C")) {
                                java.util.concurrent.locks.LockSupport.parkNanos(80_000_000L);
                                caller.interrupt();
                            }
                            java.util.concurrent.locks.LockSupport.parkNanos(1_000_000_000L);
                            return new ProcurementAgents.Quote(q, 1);
                        });
                    });
                    return false;
                } catch (IllegalStateException e) {
                    return e.getCause() instanceof InterruptedException;
                } finally {
                    Thread.interrupted();
                }
            });
            assertThat(stopped.get(8, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(traces.history(task.id(), user).events())
                    .extracting(Evidence::eventType)
                    .containsExactly(Evidence.Kind.ROOT);
            assertThat(ledger.orders(task.id())).isEmpty();
            assertThat(calls.calls(task.id(), user))
                    .hasSize(4)
                    .allMatch(a -> a.status() == CallHistory.Status.INCOMPLETE);
        }
    }
}
