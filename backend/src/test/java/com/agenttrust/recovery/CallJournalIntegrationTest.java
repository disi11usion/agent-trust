package com.agenttrust.recovery;

import static com.agenttrust.procurement.demo.Scenario.*;
import static com.agenttrust.trace.CallHistory.Status.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.CallStartRepository;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.procurement.LedgerRepository;
import com.agenttrust.procurement.ProcurementService;
import com.agenttrust.scheduling.SchedulingService;
import com.agenttrust.trace.CallHistory;
import com.agenttrust.trace.CallHistory.Attempt;
import com.agenttrust.trace.TraceService;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "spring.datasource.hikari.maximum-pool-size=2",
            "spring.datasource.hikari.connection-timeout=2000",
            "agenttrust.keys=ephemeral-test"
        })
class CallJournalIntegrationTest {
    private static final String PURCHASE = "比较两家商户，购买最低价的同款机械键盘，预算500元";
    private final String user = UUID.randomUUID().toString();

    @Autowired
    ProcurementService service;

    @Autowired
    SchedulingService scheduling;

    @Autowired
    CallHistory history;

    @Autowired
    CallStartRepository starts;

    @Autowired
    TraceService traces;

    @Autowired
    LedgerRepository ledger;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcClient jdbc;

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
    void externalReaderSeesOnlyAcceptedCallsWhileTheTaskIsLocked() throws Exception {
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
                        .containsExactly(Evidence.Kind.ROOT);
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
    void retrySharesItsLogicalKeyButReplanningCreatesANewCall() {
        var task = service.submit(user, PURCHASE).task().id();
        service.confirm(task, user, 1, RETRY_A);
        var calls = history.calls(task, user).stream()
                .filter(a -> a.agentId().equals("SearchAgent-A"))
                .toList();
        assertThat(calls).hasSize(2).extracting(Attempt::attemptId).doesNotHaveDuplicates();
        assertThat(calls)
                .extracting(Attempt::callKey)
                .containsOnly(calls.getFirst().callKey());
        assertThat(calls)
                .extracting(Attempt::startKind, Attempt::status)
                .containsExactlyInAnyOrder(tuple("ACCEPT", FAILED), tuple("RETRY", COMPLETED));
        var other = service.submit(user, PURCHASE).task().id();
        service.confirm(other, user, 1, OUT_OF_STOCK);
        assertThat(history.calls(other, user))
                .filteredOn(a -> a.agentId().equals("SearchAgent-A"))
                .hasSize(2)
                .extracting(Attempt::callKey)
                .doesNotHaveDuplicates()
                .doesNotContain(calls.getFirst().callKey());
    }

    @Test
    void failedCalendarCallIsTerminalAndOwnerScoped() {
        var id = scheduling.submit(user, "为ann,bob预约一个30分钟会议").task().id();
        scheduling.confirm(id, user, 1, SchedulingService.Scenario.INVALID_CALENDAR);
        var calls = history.calls(id, user);
        assertThat(calls).hasSize(2).allMatch(a -> a.status() == FAILED && a.terminalKind() == Evidence.Kind.FAILURE);
        assertThatThrownBy(() -> history.calls(id, UUID.randomUUID().toString()))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(404));
    }

    @ParameterizedTest
    @ValueSource(strings = {"KEY", "SIGNATURE", "TERMINAL"})
    void unverifiedEvidenceCannotExplainCompletion(String damage) {
        var id = service.submit(user, PURCHASE).task().id();
        var result = service.confirm(id, user, 1, STANDARD);
        var before = traces.review(result.eventId(), user);
        transactions.executeWithoutResult(tx -> {
            String sql = switch (damage) {
                case "KEY" -> "UPDATE call_starts SET call_key=repeat('0',64) WHERE task_id=:task";
                case "SIGNATURE" -> "UPDATE call_starts SET signature='bad' WHERE task_id=:task";
                default -> "UPDATE execution_events SET signature='bad' WHERE task_id=:task AND event_type='RETURN'";
            };
            assertThat(jdbc.sql(sql).param("task", id).update()).isPositive();
            assertThatThrownBy(() -> history.calls(id, user))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode().value()).isEqualTo(422));
            if (!damage.equals("TERMINAL"))
                assertThat(traces.review(result.eventId(), user)).isEqualTo(before);
            tx.setRollbackOnly();
        });
    }

    @Test
    void oneAttemptCannotBeRecordedTwice() {
        var id = service.submit(user, PURCHASE).task().id();
        service.confirm(id, user, 1, STANDARD);
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO call_starts SELECT * FROM call_starts WHERE task_id=:task LIMIT 1
                """).param("task", id).update())
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(starts.starts(id)).hasSize(6);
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
