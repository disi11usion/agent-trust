package com.agenttrust.recovery;

import static com.agenttrust.procurement.demo.Scenario.*;
import static com.agenttrust.trace.CallHistory.Status.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.scheduling.SchedulingService;
import com.agenttrust.trace.CallHistory.Attempt;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CallJournalIntegrationTest extends CallJournalTestSupport {
    @Autowired
    DataSource pool;

    @Test
    void journalCommitsWithAllWorkflowConnectionsHeld() throws Exception {
        var task = service.submit(user, PURCHASE).task().id();
        try (var reserved = pool.getConnection()) {
            assertThat(reserved.isValid(1)).isTrue();
            service.confirm(task, user, 1, STANDARD);
        }
        assertThat(history.calls(task, user)).hasSize(6).allMatch(a -> a.status() == COMPLETED);
    }

    @Test
    void externalReaderSeesCommittedDispatchesWithoutHoldingTheTaskLock() throws Exception {
        var id = scheduling.submit(user, "为ann,bob预约一个30分钟会议").task().id();
        var ready = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var job = threads.submit(() -> scheduling.confirm(id, user, 1, SchedulingService.Scenario.STANDARD, q -> {
                ready.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("Reader did not finish");
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                return new com.agenttrust.scheduling.SchedulingAgents.Availability(q, "");
            }));
            try {
                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(history.calls(id, user)).hasSize(2).allMatch(a -> a.status() == INCOMPLETE);
                assertThat(traces.history(id, user).events())
                        .extracting(Evidence::eventType)
                        .containsExactly(
                                Evidence.Kind.ROOT,
                                Evidence.Kind.AUTHORIZE,
                                Evidence.Kind.DELEGATE,
                                Evidence.Kind.ACCEPT,
                                Evidence.Kind.DELEGATE,
                                Evidence.Kind.ACCEPT);
                assertThat(jdbc.sql("SELECT id FROM tasks WHERE id=:id FOR UPDATE NOWAIT")
                                .param("id", id)
                                .query(java.util.UUID.class)
                                .single())
                        .isEqualTo(id);
            } finally {
                release.countDown();
            }
            assertThat(job.get(5, TimeUnit.SECONDS).receipt()).isNotBlank();
        }
        assertThat(history.calls(id, user)).hasSize(4).allMatch(a -> a.status() == COMPLETED);
    }

    @Test
    void committedRootSurvivesTwoRollbacksAndAConfirmedRetry() {
        var task = service.submit(user, PURCHASE).task().id();
        for (int i = 1; i <= 2; i++) {
            transactions.executeWithoutResult(tx -> {
                service.confirm(task, user, 1, STANDARD);
                assertThat(ledger.orders(task)).hasSize(1);
                tx.setRollbackOnly();
            });
            assertThat(history.calls(task, user)).hasSize(i * 6).allMatch(a -> a.status() == INCOMPLETE);
            assertThat(ledger.orders(task)).isEmpty();
            assertThat(ledger.payments(task)).isEmpty();
            assertThat(traces.history(task, user).events())
                    .extracting(Evidence::eventType)
                    .containsExactly(Evidence.Kind.ROOT);
        }
        var previous = history.calls(task, user);
        var result = service.confirm(task, user, 1, STANDARD);
        var calls = history.calls(task, user);
        assertThat(calls).hasSize(18).containsAll(previous);
        assertThat(calls).extracting(Attempt::attemptId).doesNotHaveDuplicates();
        assertThat(calls).extracting(Attempt::startEventId).doesNotHaveDuplicates();
        var complete = calls.stream().filter(a -> a.status() == COMPLETED).toList();
        assertThat(complete).hasSize(6).extracting(Attempt::callKey).doesNotHaveDuplicates();
        for (var attempt : complete) {
            assertThat(previous)
                    .filteredOn(a -> a.callKey().equals(attempt.callKey()))
                    .hasSize(2)
                    .allMatch(a -> a.agentId().equals(attempt.agentId()));
        }
        assertThat(ledger.orders(task)).hasSize(1);
        assertThat(ledger.payments(task)).isEmpty();
        assertThat(traces.review(result.paymentRequestId(), user)
                        .execution()
                        .status()
                        .name())
                .isEqualTo("PROPOSED");
    }

    @Test
    void uncommittedSubmissionLeavesNoOrphanStarts() {
        var task = transactions.execute(tx -> {
            var id = service.submit(user, PURCHASE).task().id();
            service.confirm(id, user, 1, STANDARD);
            assertThat(starts.starts(id)).hasSize(6);
            tx.setRollbackOnly();
            return id;
        });
        assertThat(starts.starts(task)).isEmpty();
    }
}
