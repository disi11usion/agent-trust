package com.agenttrust.recovery;

import static com.agenttrust.procurement.demo.Scenario.*;
import static com.agenttrust.trace.CallHistory.Status.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.scheduling.SchedulingService;
import com.agenttrust.trace.CallHistory.Attempt;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.server.ResponseStatusException;

class CallIntegrityIntegrationTest extends CallJournalTestSupport {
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
}
