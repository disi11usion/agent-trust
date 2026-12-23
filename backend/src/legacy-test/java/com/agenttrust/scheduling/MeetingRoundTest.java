package com.agenttrust.scheduling;

import static com.agenttrust.scheduling.SchedulingService.Scenario.STANDARD;
import static org.assertj.core.api.Assertions.*;

import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.*;

@Transactional(propagation = Propagation.NOT_SUPPORTED)
class MeetingRoundTest extends SchedulingTestSupport {
    @Autowired
    com.zaxxer.hikari.HikariDataSource pool;

    @Test
    void revokeBetweenRounds() throws Exception {
        var task = service.submit(user, TWO).task().id();
        var ready = new CountDownLatch(2);
        var unblock = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var job = threads.submit(() -> service.confirm(task, user, 1, STANDARD, q -> {
                ready.countDown();
                try {
                    unblock.await(4, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                return new SchedulingAgents.Availability(q, "");
            }));
            try {
                assertThat(ready.await(4, TimeUnit.SECONDS)).isTrue();
                assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isZero();
                workflow.revoke(task, user, 1);
            } finally {
                unblock.countDown();
            }
            assertThatThrownBy(() -> job.get(4, TimeUnit.SECONDS)).cause().hasMessageContaining("REVOKED");
            assertThat(bookings.bookings(task)).isEmpty();
            assertThat(jdbc.sql(
                                    "SELECT count(*) FROM tool_dispatches WHERE task_id=:id AND status='CANCELLED' AND discarded_at IS NOT NULL")
                            .param("id", task)
                            .query(Integer.class)
                            .single())
                    .isEqualTo(2);
        }
    }

    @Test
    void interruptedLookupsCanOnlyResumeOnce() {
        var task = service.submit(user, TWO).task().id();
        assertThatThrownBy(() -> service.confirm(task, user, 1, STANDARD, q -> {
                    throw new AssertionError("lost");
                }))
                .hasMessage("lost");
        assertThatThrownBy(() -> service.recover(task, user, 1, "STANDARD")).hasMessageContaining("IN_FLIGHT");
        assertThat(jdbc.sql("UPDATE confirmation_runs SET lease_expires_at=clock_timestamp() WHERE task_id=:id")
                        .param("id", task)
                        .update())
                .isOne();
        var outcome = service.recover(task, user, 1, "STANDARD");
        assertThat(outcome.receipt()).isNotBlank();
        assertThat(service.confirm(task, user, 1, STANDARD).replay()).isTrue();
        assertThat(bookings.bookings(task)).hasSize(1);
        assertThat(traces.history(task, user).events())
                .filteredOn(e -> e.eventType() == com.agenttrust.evidence.Evidence.Kind.RETRY)
                .hasSize(2);
    }
}
