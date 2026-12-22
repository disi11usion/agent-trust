package com.agenttrust.trace;

import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.*;
import com.agenttrust.procurement.ProcurementAgents;
import com.agenttrust.procurement.ProcurementAgents.*;
import com.agenttrust.runtime.*;
import com.agenttrust.scheduling.*;
import com.agenttrust.shared.Telemetry;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class ToolCoverageIntegrationTest extends TraceTestSupport {
    @Autowired
    CallHistory history;

    @Autowired
    SchedulingService scheduling;

    @Autowired
    Telemetry telemetry;

    @Test
    void compareIndependentTestObservationsWithPersistedAttempts() {
        var seen = new ConcurrentLinkedQueue<AgentTraceContext>();
        var id = service.submit(user, PURCHASE).task().id();
        var c = workflow.confirm(id, user, 1, procurement.id());
        var agents = new ProcurementAgents(c.writer(), telemetry, 2000);
        var first = new AtomicReference<Query>();
        var answers = agents.search(agents.plan(c.authorization()), "KB-1", true, q -> {
            observe(seen, q.context());
            if (q.merchant().equals("A")) {
                if (first.compareAndSet(null, q)) throw new QueryTool.TimedOut();
                return new Quote(first.get(), 45000);
            }
            return new Quote(q, 45000);
        });
        assertThat(answers.getFirst().output()).containsEntry("error", "INVALID_TOOL_RESULT");
        assertThat(answers.subList(1, 3))
                .extracting(e -> e.output().get("merchantId"))
                .containsExactly("B", "C");
        assertThat(coverage(id, seen)).containsExactlyInAnyOrder("TIMEOUT", "INVALID_RESULT", "RETURNED", "RETURNED");

        var meeting = scheduling.submit(user, "为ann,bob预约一个30分钟会议").task().id();
        var observed = new ConcurrentLinkedQueue<AgentTraceContext>();
        scheduling.confirm(meeting, user, 1, SchedulingService.Scenario.STANDARD, q -> {
            observe(observed, q.context());
            return new SchedulingAgents.Availability(q, "");
        });
        assertThat(coverage(meeting, observed)).containsExactly("RETURNED", "RETURNED");
        var other = scheduling.submit(user, "为ann,bob预约一个30分钟会议").task().id();
        scheduling.confirm(
                other,
                user,
                1,
                SchedulingService.Scenario.STANDARD,
                q -> new SchedulingAgents.Availability(
                        new SchedulingAgents.Lookup(
                                observed.stream()
                                        .filter(ctx ->
                                                ctx.agentId().equals(q.context().agentId()))
                                        .findFirst()
                                        .orElseThrow(),
                                q.attendee()),
                        ""));
        assertThat(history.calls(other, user)).allMatch(a -> "INVALID_RESULT".equals(a.toolStatus()));
    }

    private static void observe(Queue<AgentTraceContext> observed, AgentTraceContext ctx) {
        assertThat(Thread.currentThread().isVirtual()).isTrue();
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
        observed.add(ctx);
    }

    private List<String> coverage(UUID id, Queue<AgentTraceContext> actual) {
        var attempts = history.calls(id, user).stream()
                .filter(a -> a.toolName() != null)
                .toList();
        assertThat(attempts)
                .extracting(CallHistory.Attempt::attemptId)
                .doesNotHaveDuplicates()
                .containsExactlyInAnyOrderElementsOf(
                        actual.stream().map(AgentTraceContext::attemptId).toList());
        assertThat(attempts).allMatch(a -> a.requestDigest().length() == 64 && a.terminalEventId() != null);
        return attempts.stream().map(CallHistory.Attempt::toolStatus).toList();
    }

    @Test
    void admissionAndPersistenceMustSucceedBeforeDispatch() {
        var id = service.submit(user, PURCHASE).task().id();
        var c = workflow.confirm(id, user, 1, procurement.id());
        var agents = new ProcurementAgents(c.writer(), telemetry, 500);
        var plan = agents.plan(c.authorization());
        var invoked = new AtomicInteger();
        QueryTool<Query, Quote> tool = q -> {
            invoked.incrementAndGet();
            return null;
        };
        assertThatThrownBy(() -> agents.search(plan, "OTHER", false, tool)).hasMessage("INVALID_DELEGATION");
        var start = c.writer()
                .acceptTool(
                        "SearchAgent-A",
                        "SEARCH",
                        plan,
                        Map.of("merchantId", "A", "productId", "KB-1", "tool", "catalog_search"));
        var invalid = new TracedInvocations.Call<>(start, new Query(AgentTraceContext.from(start), "B", "KB-1"));
        var runtime = new TracedInvocations(c.writer(), telemetry, 500);
        assertThatThrownBy(() -> runtime.parallel(List.of(invalid), tool, (s, q, r) -> s))
                .isInstanceOf(IllegalStateException.class);
        // Pending ROOT uses the current transaction. Shadow only this connection's journal.
        jdbc.sql("CREATE TEMP TABLE call_starts (LIKE public.call_starts, CHECK(false)) ON COMMIT DROP")
                .update();
        assertThatThrownBy(() -> agents.search(plan, "KB-1", false, tool))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(invoked.get()).isZero();
    }

    @Test
    void missingJournalIsNotSuccessfulCoverage() {
        var id = run(com.agenttrust.procurement.demo.Scenario.STANDARD).taskId();
        jdbc.sql("DELETE FROM call_starts WHERE task_id=:id").param("id", id).update();
        assertThatThrownBy(() -> history.calls(id, user))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void nonCooperativeLookupDoesNotHoldTheOrchestrator() {
        var id = service.submit(user, PURCHASE).task().id();
        var c = workflow.confirm(id, user, 1, procurement.id());
        var agents = new ProcurementAgents(c.writer(), telemetry, 100);
        var release = new CountDownLatch(1);
        var plan = agents.plan(c.authorization());
        long begin = System.nanoTime();
        try {
            var results = agents.search(plan, "KB-1", false, q -> {
                if (q.merchant().equals("B")) {
                    long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                    while (System.nanoTime() < end) {
                        try {
                            if (release.await(50, TimeUnit.MILLISECONDS)) break;
                        } catch (InterruptedException ignored) {
                        }
                    }
                }
                return new Quote(q, 45000);
            });
            assertThat(results.get(1).output()).containsEntry("error", "TIMEOUT");
            assertThat(System.nanoTime() - begin).isLessThan(TimeUnit.SECONDS.toNanos(2));
        } finally {
            release.countDown();
        }
    }

    @Test
    void contradictoryTerminalsDoNotBecomeACoverageSuccess() {
        var task = service.submit(user, PURCHASE).task();
        var c = workflow.confirm(task.id(), user, 1, procurement.id());
        var w = c.writer();
        var plan = new ProcurementAgents(w, telemetry, 500).plan(c.authorization());
        var start = w.acceptTool(
                "SearchAgent-A",
                "SEARCH",
                plan,
                Map.of("merchantId", "A", "productId", "KB-1", "tool", "catalog_search"));
        for (var code : List.of("TIMEOUT", "TOOL_EXCEPTION"))
            w.step(Evidence.Kind.FAILURE, start, Map.of("error", code), Evidence.Source.TRUSTED_PLATFORM);
        assertThatThrownBy(() -> history.calls(task.id(), user))
                .isInstanceOf(JournalConflict.class)
                .hasMessageContaining("CONFLICTING_CALL_HISTORY");
    }
}
