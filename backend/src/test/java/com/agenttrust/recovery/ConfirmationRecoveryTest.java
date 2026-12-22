package com.agenttrust.recovery;

import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.workflow.ConfirmationRecovery;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.server.ResponseStatusException;

class ConfirmationRecoveryTest extends CallJournalTestSupport {
    @Autowired
    ConfirmationRecovery recovery;

    @Autowired
    TaskWorkflow workflow;

    @Test
    void activeOwnerCannotBeDisplaced() throws Exception {
        var task = service.submit(user, PURCHASE).task().id();
        assertThatThrownBy(() -> recovery.recover(task, user, 1, "STANDARD", service))
                .isInstanceOf(ResponseStatusException.class);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var ready = new CountDownLatch(1);
            var done = new CountDownLatch(1);
            var job = pool.submit(() -> transactions.execute(_ -> {
                var order = service.confirm(task, user, 1, STANDARD);
                ready.countDown();
                try {
                    if (!done.await(10, TimeUnit.SECONDS)) throw new AssertionError();
                } catch (InterruptedException ex) {
                    throw new AssertionError(ex);
                }
                return order;
            }));
            try {
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> recovery.recover(task, user, 1, "STANDARD", service))
                        .isInstanceOfSatisfying(
                                ResponseStatusException.class,
                                e -> assertThat(e.getReason()).isEqualTo("IN_FLIGHT"));
            } finally {
                done.countDown();
            }
            assertThat(job.get().paymentRequestId()).isNotNull();
        }
        assertThat(ledger.orders(task)).hasSize(1);
    }

    @Test
    void unknownResultNeverChangesScopeOrExecutesPayment() {
        var task = service.submit(user, PURCHASE).task().id();
        transactions.executeWithoutResult(tx -> {
            service.confirm(task, user, 1, STANDARD);
            tx.setRollbackOnly();
        });
        assertThatThrownBy(() -> service.confirm(task, user, 1, WRONG_CHOICE))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> recovery.recover(task, "other", 1, "STANDARD", service))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(404));
        assertThat(ledger.orders(task)).isEmpty();
        var first = recovery.recover(task, user, 1, "STANDARD", service);
        assertThat(first.replay()).isFalse();
        workflow.execute(first.paymentRequestId(), user);
        var before = traces.history(task, user);
        var replay = service.confirm(task, user, 1, STANDARD);
        assertThat(replay.replay()).isTrue();
        assertThat(replay.paymentRequestId()).isEqualTo(first.paymentRequestId());
        assertThat(traces.history(task, user)).isEqualTo(before);
        assertThat(ledger.orders(task)).hasSize(1);
        assertThat(ledger.payments(task)).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"STANDARD", "NO_COMMON_SLOT", "OMIT_LAST_ATTENDEE"})
    void schedulingReplaysTheOriginalOutcome(String inputs) {
        var id = scheduling.submit(user, "为ann,bob预约一个30分钟会议").task().id();
        var first = scheduling.confirm(id, user, 1, inputs);
        var before = traces.history(id, user);
        var next = recovery.recover(id, user, 1, inputs, scheduling);
        assertThat(next.replay()).isTrue();
        assertThat(next)
                .usingRecursiveComparison()
                .ignoringFields("replay", "assessment.findings", "assessment.firstDeviation")
                .isEqualTo(first);
        assertThat(traces.history(id, user)).isEqualTo(before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLAIM", "RESULT", "LEDGER", "TAIL"})
    void damagedHistoryCannotBeReplayed(String damage) {
        var id = service.submit(user, PURCHASE).task().id();
        service.confirm(id, user, 1, STANDARD);
        transactions.executeWithoutResult(tx -> {
            var sql = switch (damage) {
                case "CLAIM" -> "UPDATE confirmation_runs SET signature='bad' WHERE task_id=:id";
                case "RESULT" -> "UPDATE confirmation_runs SET result_signature='bad' WHERE task_id=:id";
                case "LEDGER" -> "DELETE FROM orders WHERE task_id=:id";
                default -> "UPDATE execution_events SET signature='bad' WHERE task_id=:id AND action='PAY'";
            };
            assertThat(jdbc.sql(sql).param("id", id).update()).isPositive();
            assertThatThrownBy(() -> service.confirm(id, user, 1, STANDARD))
                    .isInstanceOf(ResponseStatusException.class);
            tx.setRollbackOnly();
        });
        assertThat(ledger.orders(id)).hasSize(1);
    }
}
