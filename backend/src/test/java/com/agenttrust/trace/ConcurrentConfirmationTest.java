package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.STANDARD;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenttrust.gateway.CriticalGateway.Outcome;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.*;

class ConcurrentConfirmationTest extends TraceTestSupport {
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void simultaneousRetriesOfAnUnknownOutcomeCommitOnce() throws Exception {
        var task = service.submit(user, PURCHASE).task().id();
        transactions.executeWithoutResult(tx -> {
            service.confirm(task, user, 1, STANDARD);
            tx.setRollbackOnly();
        });
        var barrier = new CyclicBarrier(8);
        var pids = ConcurrentHashMap.<Integer>newKeySet();
        try (var pool = Executors.newFixedThreadPool(8)) {
            var jobs = new ArrayList<Future<Outcome>>();
            for (int i = 0; i < 8; i++)
                jobs.add(pool.submit(() -> transactions.execute(_ -> {
                    pids.add(jdbc.sql("SELECT pg_backend_pid()")
                            .query(Integer.class)
                            .single());
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                    } catch (Exception e) {
                        throw new AssertionError(e);
                    }
                    return service.confirm(task, user, 1, STANDARD);
                })));
            var results = new ArrayList<Outcome>();
            for (var job : jobs) results.add(job.get(20, TimeUnit.SECONDS));
            assertThat(pids).hasSize(8);
            assertThat(results).filteredOn(r -> !r.replay()).hasSize(1);
            for (var result : results) {
                assertThat(result.paymentRequestId()).isNotNull();
                assertThat(result)
                        .usingRecursiveComparison()
                        .ignoringFields("replay")
                        .isEqualTo(results.getFirst());
            }
        }
        assertThat(ledger.orders(task)).hasSize(1);
        assertThat(payments(task)).isZero();
        assertThat(traces.history(task, user).decisions()).hasSize(1);
    }
}
