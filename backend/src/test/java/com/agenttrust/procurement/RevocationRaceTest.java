package com.agenttrust.procurement;

import static com.agenttrust.procurement.demo.Scenario.*;
import static java.util.concurrent.TimeUnit.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.task.*;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=ephemeral-test"
        })
class RevocationRaceTest {
    @Autowired
    ProcurementService service;

    @Autowired
    TaskWorkflow workflow;

    @Autowired
    TaskRepository tasks;

    @Autowired
    LedgerRepository ledger;

    @Autowired
    org.springframework.jdbc.core.simple.JdbcClient jdbc;

    @Autowired
    org.springframework.transaction.support.TransactionTemplate transactions;

    final String user = UUID.randomUUID().toString();

    @Autowired
    com.agenttrust.trace.TraceService traces;

    @org.junit.jupiter.api.RepeatedTest(4)
    void orderWinsBeforeRevocation() {
        var id = service.submit(user, "比较三家商户，购买最低价的同款机械键盘，预算500元").task().id();
        var result = service.confirm(id, user, 1, STANDARD);
        workflow.revoke(id, user, 1);
        assertThat(tasks.owned(id, user).status()).isEqualTo(TaskStatus.RUNNING);
        assertThat(traces.history(id, user).events().getLast().eventType())
                .isEqualTo(com.agenttrust.evidence.Evidence.Kind.REVOKE);
        assertThat(traces.review(result.paymentRequestId(), user).authorizationActiveNow())
                .isFalse();
        assertThat(workflow.execute(result.paymentRequestId(), user)
                        .assessment()
                        .reasonCode())
                .isEqualTo("REVOKED");
        assertThat(tasks.owned(id, user).status()).isEqualTo(TaskStatus.DENIED);
        assertThat(ledger.orders(id)).hasSize(1);
        assertThat(ledger.payments(id)).isEmpty();
    }

    // An independent blocker queues both real production requests in a known order.
    @org.junit.jupiter.api.RepeatedTest(8)
    void race(org.junit.jupiter.api.RepetitionInfo repetition) throws Exception {
        boolean cancelFirst = repetition.getCurrentRepetition() % 2 == 0;
        var id = service.submit(user, SearchLoadTest.PURCHASE).task().id();
        var entered = new CountDownLatch(2);
        var finish = new CountDownLatch(1);
        var revoke = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var job = pool.submit(() -> service.confirm(id, user, 1, STANDARD, q -> {
                entered.countDown();
                try {
                    if (!finish.await(4, SECONDS)) throw new AssertionError();
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                return new ProcurementAgents.Quote(q, q.merchant().equals("A") ? 45000 : 46200);
            }));
            var cancellation = pool.submit(() -> {
                if (!revoke.await(5, SECONDS)) throw new AssertionError();
                workflow.revoke(id, user, 1);
                return true;
            });
            assertThat(entered.await(4, SECONDS)).isTrue();
            transactions.executeWithoutResult(_ -> {
                tasks.lock(id, user);
                (cancelFirst ? revoke : finish).countDown();
                awaitBlocked(1);
                (cancelFirst ? finish : revoke).countDown();
                awaitBlocked(2);
            });
            assertThat(cancellation.get(4, SECONDS)).isTrue();
            if (cancelFirst) {
                assertThatThrownBy(() -> job.get(4, SECONDS)).cause().hasMessageContaining("REVOKED");
                assertThat(ledger.orders(id)).isEmpty();
                assertThat(tasks.owned(id, user).status()).isEqualTo(TaskStatus.CANCELLED);
            } else {
                var request = job.get(4, SECONDS).paymentRequestId();
                assertThat(ledger.orders(id)).hasSize(1);
                assertThat(workflow.execute(request, user).assessment().reasonCode())
                        .isEqualTo("REVOKED");
            }
            assertThat(ledger.payments(id)).isEmpty();
        }
    }

    void awaitBlocked(int expected) {
        long end = System.nanoTime() + SECONDS.toNanos(1);
        do {
            int count = jdbc.sql("""
                    SELECT count(DISTINCT l.pid) FROM pg_locks l
                    WHERE l.relation='tasks'::regclass AND l.mode='RowShareLock'
                    AND l.pid<>pg_backend_pid() AND cardinality(pg_blocking_pids(l.pid))>0
                    """).query(Integer.class).single();
            if (count == expected) return;
            java.util.concurrent.locks.LockSupport.parkNanos(MILLISECONDS.toNanos(3));
        } while (System.nanoTime() < end);
        throw new AssertionError("Missing blocked requests: " + expected);
    }
}
