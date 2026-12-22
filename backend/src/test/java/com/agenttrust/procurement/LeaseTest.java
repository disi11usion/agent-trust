package com.agenttrust.procurement;

import static com.agenttrust.procurement.demo.Scenario.*;
import static java.util.concurrent.TimeUnit.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.task.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=ephemeral-test"
        })
class LeaseTest {
    @Autowired
    ProcurementService service;

    @Autowired
    TaskRepository tasks;

    @Autowired
    LedgerRepository ledger;

    @Autowired
    org.springframework.jdbc.core.simple.JdbcClient jdbc;

    @Autowired
    com.agenttrust.workflow.ConfirmationRecovery recovery;

    @Autowired
    com.agenttrust.trace.CallHistory calls;

    @Autowired
    com.agenttrust.trace.TraceService traces;

    final String user = UUID.randomUUID().toString();

    UUID submit() {
        return service.submit(user, "比较三家商户，购买最低价的同款机械键盘，预算500元").task().id();
    }

    void expire(UUID id) {
        assertThat(jdbc.sql("""
                UPDATE confirmation_runs SET lease_expires_at=clock_timestamp()-interval '1 second'
                WHERE task_id=:id AND lease_owner IS NOT NULL AND event_id IS NULL
                """).param("id", id).update()).isOne();
    }

    @Autowired
    com.agenttrust.evidence.DispatchRepository dispatches;

    @Autowired
    com.agenttrust.workflow.TaskWorkflow workflow;

    @Test
    void expiredHolderCannotReleaseButOwnerCanStillRevoke() {
        var id = submit();
        assertThatThrownBy(() -> service.confirm(id, user, 1, STANDARD, q -> {
                    throw new AssertionError("lost");
                }))
                .hasMessage("lost");
        var holder = dispatches.lease(id).owner();
        expire(id);
        var pending = dispatches.pending(id, calls.checkedEvents(tasks.owned(id, user)));
        assertThatThrownBy(() -> dispatches.publish(id, holder, pending, 2000))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("409");
        assertThatThrownBy(() -> dispatches.release(id, holder)).hasMessageContaining("409");
        assertThat(dispatches.lease(id).owner()).isEqualTo(holder);
        workflow.revoke(id, user, 1);
        assertThat(tasks.owned(id, user).status()).isEqualTo(TaskStatus.CANCELLED);
        assertThat(ledger.orders(id)).isEmpty();
    }

    @Test
    void staleOwnerCannotCommit() throws Exception {
        var id = submit();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor();
                var tool = new DelayedCatalog(DelayedCatalog.Mode.DELAY)) {
            var old = pool.submit(() -> service.confirm(id, user, 1, STANDARD, tool));
            tool.awaitSearch();
            assertThatThrownBy(() -> recovery.recover(id, user, 1, "STANDARD", service))
                    .hasMessageContaining("409")
                    .hasMessageContaining("IN_FLIGHT");
            assertThatThrownBy(() -> service.confirm(id, user, 1, WRONG_CHOICE)).hasMessageContaining("409");
            expire(id);
            var result = recovery.recover(id, user, 1, "STANDARD", service);
            assertThat(result.paymentRequestId()).isNotNull();
            var before = traces.history(id, user);
            tool.release.countDown();
            assertThatThrownBy(() -> old.get(4, SECONDS)).cause().hasMessageContaining("409");
            assertThat(traces.history(id, user)).isEqualTo(before);
            assertThat(ledger.orders(id)).hasSize(1);
            assertThat(ledger.payments(id)).isEmpty();
            assertThat(calls.calls(id, user))
                    .filteredOn(a -> "UNKNOWN".equals(a.toolStatus()))
                    .hasSize(3);
            assertThat(calls.calls(id, user))
                    .filteredOn(a -> "RETURNED".equals(a.toolStatus()))
                    .hasSize(3);
        }
    }

    @Test
    void ordinaryDuplicateWaitsForDatabaseExpiry() {
        var id = submit();
        assertThatThrownBy(() -> service.confirm(id, user, 1, RETRY_A, q -> {
                    throw new AssertionError("lost");
                }))
                .hasMessage("lost");
        assertThat(jdbc.sql("""
                SELECT count(*) FROM tool_dispatches d JOIN confirmation_runs r USING(task_id)
                WHERE d.task_id=:id AND d.status='PENDING' AND r.lease_expires_at=d.deadline_at+interval '10 seconds'
                """).param("id", id).query(Integer.class).single()).isEqualTo(3);
        long begin = System.nanoTime();
        var order = service.confirm(id, user, 1, RETRY_A);
        double ms = SearchLoadTest.elapsed(begin);
        assertThat(order.paymentRequestId()).isNotNull();
        assertThat(ledger.orders(id)).hasSize(1);
        assertThat(ledger.payments(id)).isEmpty();
        assertThat(calls.calls(id, user))
                .filteredOn(a -> "SEARCH".equals(a.action()))
                .hasSize(6);
        assertThat(jdbc.sql("""
                SELECT count(*) FROM tool_dispatches d JOIN confirmation_runs r USING(task_id)
                WHERE d.task_id=:id AND d.status='UNKNOWN' AND d.finished_at>=d.deadline_at+interval '10 seconds'
                AND r.lease_owner IS NULL AND r.lease_expires_at IS NULL
                """).param("id", id).query(Integer.class).single()).isEqualTo(3);
        System.out.printf("DIST42 naturalLeaseMs=%.2f%n", ms);
    }

    @Test
    void unknownTwiceStops() {
        var id = submit();
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> service.confirm(id, user, 1, STANDARD, q -> {
                        throw new AssertionError("lost");
                    }))
                    .isInstanceOf(AssertionError.class)
                    .hasMessage("lost");
            expire(id);
        }
        var failed = recovery.recover(id, user, 1, "STANDARD", service);
        assertThat(failed.paymentRequestId()).isNull();
        assertThat(tasks.owned(id, user).status()).isEqualTo(TaskStatus.FAILED);
        assertThat(calls.calls(id, user))
                .filteredOn(a -> "SEARCH".equals(a.action()))
                .hasSize(6)
                .allMatch(a -> "UNKNOWN".equals(a.toolStatus())
                        && a.terminalKind() == com.agenttrust.evidence.Evidence.Kind.FAILURE);
        assertThat(traces.history(id, user).events())
                .filteredOn(e -> "RESULT_UNKNOWN".equals(e.output().get("error")))
                .hasSize(6);
        assertThat(service.confirm(id, user, 1, STANDARD).replay()).isTrue();
        assertThat(ledger.orders(id)).isEmpty();
        assertThat(ledger.payments(id)).isEmpty();
    }

    @Test
    void concurrentConfirmations() throws Exception {
        var id = submit();
        var barrier = new CyclicBarrier(8);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor();
                var tool = new DelayedCatalog(DelayedCatalog.Mode.DELAY)) {
            var jobs = new ArrayList<Future<com.agenttrust.gateway.CriticalGateway.Outcome>>();
            for (int i = 0; i < 8; i++)
                jobs.add(pool.submit(() -> {
                    barrier.await(4, SECONDS);
                    return service.confirm(id, user, 1, STANDARD, tool);
                }));
            tool.awaitSearch();
            tool.release.countDown();
            var results = new ArrayList<com.agenttrust.gateway.CriticalGateway.Outcome>();
            for (var job : jobs) results.add(job.get(10, SECONDS));
            assertThat(results).filteredOn(r -> !r.replay()).hasSize(1);
            for (var result : results)
                assertThat(result)
                        .usingRecursiveComparison()
                        .ignoringFields("replay")
                        .isEqualTo(results.getFirst());
            assertThat(tool.attempts).hasSize(3);
            assertThat(ledger.orders(id)).hasSize(1);
            assertThat(ledger.payments(id)).isEmpty();
        }
    }

    @Test
    void inconsistentDispatchRejected() {
        var id = submit();
        assertThatThrownBy(() -> service.confirm(id, user, 1, STANDARD, q -> {
                    throw new AssertionError("lost");
                }))
                .hasMessage("lost");
        expire(id);
        assertThat(jdbc.sql("UPDATE tool_dispatches SET request_digest=repeat('0',64) WHERE task_id=:id")
                        .param("id", id)
                        .update())
                .isEqualTo(3);
        assertThatThrownBy(() -> service.confirm(id, user, 1, STANDARD)).hasMessageContaining("409");
        assertThat(ledger.orders(id)).isEmpty();
    }
}
