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

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test?ApplicationName=dist42_observed",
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
    com.zaxxer.hikari.HikariDataSource pool;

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
    void revokeDuringSearch() throws Exception {
        var id = submit();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor();
                var tool = new DelayedCatalog(DelayedCatalog.Mode.DELAY)) {
            var job = executor.submit(() -> service.confirm(id, user, 1, STANDARD, tool));
            tool.awaitSearch();
            assertThat(tasks.owned(id, user).status()).isEqualTo(TaskStatus.AUTHORIZED);
            assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isZero();
            assertThat(jdbc.sql("SELECT current_setting('application_name')")
                            .query(String.class)
                            .single())
                    .isEqualTo("dist42_observed");
            var observed = jdbc.sql("""
                SELECT count(*) FROM pg_stat_activity a LEFT JOIN pg_locks l ON l.pid=a.pid
                WHERE a.datname=current_database() AND a.application_name='dist42_observed'
                AND a.pid<>pg_backend_pid() AND (a.xact_start IS NOT NULL OR l.relation='tasks'::regclass)
                """).query(Integer.class).single();
            assertThat(observed).isZero();
            assertThat(jdbc.sql("SELECT id FROM tasks WHERE id=:id FOR UPDATE NOWAIT")
                            .param("id", id)
                            .query(UUID.class)
                            .single())
                    .isEqualTo(id);
            long start = System.nanoTime();
            workflow.revoke(id, user, 1);
            double elapsed = SearchLoadTest.elapsed(start);
            assertThat(elapsed).isLessThan(1000);
            var before = traces.history(id, user);
            assertThat(before.events().getLast().eventType()).isEqualTo(REVOKE);
            tool.release.countDown();
            assertThatThrownBy(() -> job.get(5, SECONDS))
                    .hasCauseInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                    .cause()
                    .hasMessageContaining("409")
                    .hasMessageContaining("REVOKED");
            assertThat(tasks.owned(id, user).status()).isEqualTo(TaskStatus.CANCELLED);
            assertThat(traces.history(id, user)).isEqualTo(before);
            assertThat(ledger.orders(id)).isEmpty();
            assertThat(ledger.payments(id)).isEmpty();
            assertThat(jdbc.sql("""
                SELECT count(*) FROM tool_dispatches WHERE task_id=:id AND status='CANCELLED'
                AND discarded_digest ~ '^[0-9a-f]{64}$' AND discarded_at IS NOT NULL AND discard_reason='REVOKED'
                """).param("id", id).query(Integer.class).single())
                    .isEqualTo(3);
            System.out.printf("DIST42 openOrLocked=%d active=0 revokeMs=%.3f discarded=3%n", observed, elapsed);
        }
    }
}
