package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.gateway.Verdict;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

class PaymentConcurrencyIntegrationTest extends TraceTestSupport {
    @org.springframework.beans.factory.annotation.Autowired
    CallHistory history;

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

    @Test
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void concurrentExecutionOnIndependentConnections() throws Exception {
        var result = run(STANDARD);
        var pids = ConcurrentHashMap.<Integer>newKeySet();
        // Hold all sessions at the barrier so the test exercises row locking across distinct backends.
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
            assertThat(ledger.orders(result.taskId())).hasSize(1);
            assertThat(history.rejections(result.taskId(), user)).isEmpty();
            assertThat(history.calls(result.taskId(), user))
                    .filteredOn(a -> a.toolName() != null)
                    .hasSize(3)
                    .allMatch(a -> "RETURNED".equals(a.toolStatus()));
        }
    }
}
