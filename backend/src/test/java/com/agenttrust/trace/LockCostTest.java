package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.STANDARD;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenttrust.task.TaskRepository;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.*;

class LockCostTest extends TraceTestSupport {
    @Autowired
    TaskRepository tasks;

    record Sample(int pid, long acquire, long review, String digest) {}

    @ParameterizedTest
    @ValueSource(ints = {1, 8, 16})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void serializedReconstruction(int clients) throws Exception {
        var result = run(STANDARD);
        var id = result.taskId();
        var event = result.paymentRequestId();
        var expected = traces.review(event, user).report().evidenceSnapshot();
        try (var pool = Executors.newFixedThreadPool(clients)) {
            for (int round = 0; round < 6; round++) {
                var ready = new CyclicBarrier(clients);
                var jobs = new ArrayList<Future<Sample>>();
                for (int i = 0; i < clients; i++)
                    jobs.add(pool.submit(() -> transactions.execute(_ -> {
                        int pid = jdbc.sql("SELECT pg_backend_pid()")
                                .query(Integer.class)
                                .single();
                        try {
                            ready.await(15, TimeUnit.SECONDS);
                        } catch (Exception ex) {
                            throw new AssertionError(ex);
                        }
                        long start = System.nanoTime();
                        var task = tasks.lock(id, user);
                        long acquired = System.nanoTime();
                        var snapshot = traces.snapshot(task, event, Long.MAX_VALUE);
                        var review = traces.review(task, snapshot);
                        long end = System.nanoTime();
                        assertThat(snapshot.trusted()).isTrue();
                        assertThat(review.execution().status().name()).isEqualTo("PROPOSED");
                        return new Sample(
                                pid,
                                (acquired - start) / 1000,
                                (end - acquired) / 1000,
                                review.report().evidenceSnapshot());
                    })));
                var samples = new ArrayList<Sample>();
                for (var job : jobs) samples.add(job.get(25, TimeUnit.SECONDS));
                assertThat(samples).extracting(Sample::pid).doesNotHaveDuplicates();
                assertThat(samples).extracting(Sample::digest).containsOnly(expected);
                if (round > 0)
                    for (var sample : samples)
                        System.out.printf(
                                "LOCK22 clients=%d acquire=%d review=%d%n", clients, sample.acquire(), sample.review());
            }
        }
        assertThat(ledger.orders(id)).hasSize(1);
        assertThat(payments(id)).isZero();
    }
}
