package com.agenttrust.procurement;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.procurement.demo.Scenario.*;
import static java.util.concurrent.TimeUnit.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.gateway.*;
import com.agenttrust.task.*;
import com.agenttrust.trace.*;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=ephemeral-test"
        })
class SlowSearchTest {
    final String user = UUID.randomUUID().toString();

    @Autowired
    ProcurementService service;

    @Autowired
    TaskWorkflow workflow;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TraceService traces;

    @Autowired
    LedgerRepository ledger;

    @Autowired
    CallHistory history;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transactions;

    private UUID submit() {
        return service.submit(user, "比较三家商户，购买最低价的同款机械键盘，预算500元").task().id();
    }

    @ParameterizedTest
    @EnumSource(DelayedCatalog.Mode.class)
    void collectOnlyTheSuccessfulAttempt(DelayedCatalog.Mode mode) throws Exception {
        var control = submit();
        service.confirm(control, user, 1, STANDARD);
        var expected = ledger.orders(control).getFirst();
        var id = submit();
        boolean retry = mode != DelayedCatalog.Mode.DELAY;
        try (var pool = Executors.newVirtualThreadPerTaskExecutor();
                var tool = new DelayedCatalog(mode)) {
            long start = System.nanoTime();
            var job = pool.submit(() -> service.confirm(id, user, 1, retry ? RETRY_A : STANDARD, tool));
            tool.awaitSearch();
            assertThat(job.isDone()).isFalse();
            if (!retry) tool.release.countDown();
            var order = job.get(8, SECONDS);
            long ms = NANOSECONDS.toMillis(System.nanoTime() - start);
            assertThat(order.assessment().decision()).isEqualTo(Verdict.ALLOW);
            assertThat(order.paymentRequestId()).isNotNull();
            var before = traces.history(id, user);
            var attempts = history.calls(id, user);
            var calls =
                    attempts.stream().filter(c -> "SEARCH".equals(c.action())).toList();
            assertThat(calls)
                    .hasSize(retry ? 4 : 3)
                    .extracting(CallHistory.Attempt::attemptId)
                    .containsExactlyInAnyOrderElementsOf(tool.attempts);
            assertThat(calls).filteredOn(c -> "RETURNED".equals(c.toolStatus())).hasSize(3);
            var quotes = before.events().stream()
                    .filter(e -> e.eventType() == INGEST && e.action().equals("SEARCH"))
                    .toList();
            assertThat(quotes).extracting(e -> e.output().get("merchantId")).containsExactlyInAnyOrder("A", "B", "C");
            assertThat(quotes)
                    .extracting(e -> e.output().get("priceMinor"))
                    .containsExactlyInAnyOrder("45000", "46200", "46200");
            assertThat(before.events()).filteredOn(e -> e.eventType() == RETRY).hasSize(retry ? 1 : 0);
            if (retry) {
                var a = calls.stream()
                        .filter(c -> c.agentId().equals("SearchAgent-A"))
                        .toList();
                assertThat(a).hasSize(2);
                var failed = a.stream()
                        .filter(c -> "TIMEOUT".equals(c.toolStatus()))
                        .findFirst()
                        .orElseThrow();
                var next = a.stream()
                        .filter(c -> "RETRY".equals(c.startKind()))
                        .findFirst()
                        .orElseThrow();
                assertThat(next.attemptId()).isNotEqualTo(failed.attemptId());
                assertThat(before.dependencies())
                        .contains(new Evidence.Edge(
                                next.startEventId(), failed.terminalEventId(), Evidence.Relation.RETRY_OF));
                assertThat(quotes).noneMatch(q -> q.attemptId().equals(failed.attemptId()));
                assertThat(ms).isGreaterThanOrEqualTo(2000);
            }
            var rows = ledger.orders(id);
            assertThat(rows).singleElement().satisfies(row -> {
                assertThat(row.merchantId()).isEqualTo(expected.merchantId());
                assertThat(row.amountMinor()).isEqualTo(expected.amountMinor());
            });
            assertThat(ledger.payments(id)).isEmpty();
            if (mode == DelayedCatalog.Mode.LATE)
                assertThat(tool.first.get().isAlive()).isTrue();
            tool.releaseAndJoin();
            assertThat(tool.interrupted).isEqualTo(retry);
            if (mode == DelayedCatalog.Mode.LATE) assertThat(tool.latePrice).isEqualTo(123);
            assertThat(traces.history(id, user)).isEqualTo(before);
            assertThat(history.calls(id, user)).isEqualTo(attempts);
            assertThat(ledger.orders(id)).isEqualTo(rows);
            assertThat(ledger.payments(id)).isEmpty();
            assertThat(traces.review(order.eventId(), user).execution().status())
                    .isEqualTo(ExecutionCheck.Phase.COMMITTED);
            System.out.printf(
                    "SEARCH mode=%s elapsedMs=%d searches=%d quotes=%d latePrice=%d amount=%d%n",
                    mode,
                    ms,
                    calls.size(),
                    quotes.size(),
                    tool.latePrice,
                    rows.getFirst().amountMinor());
        }
    }

    @Test
    void revokeWaitsOnConfirmAndPreventsOnlyTheLaterPayment() throws Exception {
        var id = submit();
        var holder = new CompletableFuture<Integer>();
        var waiter = new CompletableFuture<Integer>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor();
                var tool = new DelayedCatalog(DelayedCatalog.Mode.DELAY)) {
            var order = pool.submit(() -> transactions.execute(_ -> {
                holder.complete(pid());
                return service.confirm(id, user, 1, STANDARD, tool);
            }));
            tool.awaitSearch();
            var revoke = pool.submit(() -> transactions.execute(_ -> {
                waiter.complete(pid());
                long start = System.nanoTime();
                workflow.revoke(id, user, 1);
                long elapsed = System.nanoTime() - start;
                assertThat(ledger.orders(id)).hasSize(1);
                return elapsed;
            }));
            int writer = holder.get(2, SECONDS), blocked = waiter.get(2, SECONDS);
            var observed = transactions.execute(_ -> {
                assertThat(List.of(writer, blocked, pid())).doesNotHaveDuplicates();
                return observeWait(id, writer, blocked, tool);
            });
            var result = order.get(6, SECONDS);
            long elapsed = revoke.get(6, SECONDS);
            assertThat(tasks.owned(id, user).status()).isEqualTo(TaskStatus.RUNNING);
            assertThat(traces.history(id, user).events().getLast().eventType()).isEqualTo(REVOKE);
            assertThat(traces.review(result.paymentRequestId(), user).authorizationActiveNow())
                    .isFalse();
            var attempt = workflow.execute(result.paymentRequestId(), user);
            assertThat(attempt.assessment().reasonCode()).isEqualTo("REVOKED");
            assertThat(tasks.owned(id, user).status()).isEqualTo(TaskStatus.DENIED);
            assertThat(ledger.orders(id)).hasSize(1);
            assertThat(ledger.payments(id)).isEmpty();
            System.out.printf(
                    "SEARCH pgLockObservedMs=%.3f revokeCallMs=%.3f order=1 revoke=committed payment=REVOKED payments=0%n",
                    observed, elapsed / 1e6);
        }
    }

    // Sample the actual blocked PID until the lock is granted. The final sample is a lower bound.
    private double observeWait(UUID id, int writer, int blocked, DelayedCatalog tool) {
        long until = System.nanoTime() + SECONDS.toNanos(4);
        Double latest = null;
        do {
            var wait = jdbc.sql("""
                      SELECT extract(epoch FROM clock_timestamp()-waitstart)*1000
                      FROM pg_locks WHERE pid=:blocked AND NOT granted AND waitstart IS NOT NULL
                        AND :writer=ANY(pg_blocking_pids(:blocked))
                      """)
                    .param("blocked", blocked)
                    .param("writer", writer)
                    .query(Double.class)
                    .optional();
            if (wait.isPresent()) {
                if (latest == null) {
                    assertThat(tasks.owned(id, user).status()).isEqualTo(TaskStatus.PENDING_CONFIRMATION);
                    assertThat(ledger.orders(id)).isEmpty();
                    tool.release.countDown();
                }
                latest = wait.get();
            } else if (latest != null) return latest;
            java.util.concurrent.locks.LockSupport.parkNanos(MILLISECONDS.toNanos(10));
        } while (System.nanoTime() < until);
        throw new AssertionError("PostgreSQL blocking lock did not appear and clear");
    }

    private int pid() {
        return jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single();
    }
}
