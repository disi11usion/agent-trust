package com.agenttrust.scheduling;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenttrust.task.TaskStatus;
import java.util.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

class CalendarFailureIntegrationTest extends SchedulingTestSupport {
    @ParameterizedTest
    @ValueSource(
            strings = {
                "09:00-10:00,",
                ",",
                ",09:00-10:00",
                "09:00-10:00-",
                "09:00-10:00,,11:00-12:00",
                "25:00-26:00",
                "10:00-09:00",
                "09:00:00-10:00"
            })
    void strictBusyLists(String value) {
        assertThatThrownBy(() -> Slots.parse(value)).isInstanceOf(RuntimeException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"NO_COMMON_SLOT", "INVALID_TOOL_RESULT", "EMPTY", "MALFORMED", "TOOL_EXCEPTION", "TIMEOUT"})
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void signedFailureSurvivesCommit(String mode) {
        var task = service.submit(user, TWO).task();
        var outcome = service.confirm(task.id(), user, 1, SchedulingService.Scenario.STANDARD, q -> {
            if (q.attendee().equals("ann")) return new SchedulingAgents.Availability(q, "");
            return switch (mode) {
                case "NO_COMMON_SLOT" -> new SchedulingAgents.Availability(q, "09:00-18:00");
                case "TOOL_EXCEPTION" -> throw new IllegalStateException("private");
                case "TIMEOUT" -> {
                    java.util.concurrent.locks.LockSupport.parkNanos(4_000_000_000L);
                    yield null;
                }
                case "EMPTY" -> null;
                case "MALFORMED" -> new SchedulingAgents.Availability(q, "09:00-10:00,");
                default -> new SchedulingAgents.Availability(new SchedulingAgents.Lookup(null, "cai"), "");
            };
        });
        assertThat(tasks.owned(task.id(), user).status()).isEqualTo(TaskStatus.FAILED);
        var review = traces.review(outcome.eventId(), user);
        var report = review.report();
        assertThat(report.integrity().trusted()).isTrue();
        assertThat(report.current().eventType()).isEqualTo(FAILURE);
        assertThat(report.current().output())
                .containsEntry("error", Set.of("EMPTY", "MALFORMED").contains(mode) ? "INVALID_TOOL_RESULT" : mode);
        if (mode.equals("INVALID_TOOL_RESULT")) {
            assertThat(report.current().output())
                    .containsEntry("expected", "bob")
                    .containsEntry("actual", "cai");
        }
        assertThat(review.historicalAssessment()).isNull();
        assertThat(review.recordedDecision()).isNull();
        assertThat(review.requestPreview()).isNull();
        assertThat(review.execution().status().name()).isEqualTo("NOT_REQUESTED");
        var events = traces.history(task.id(), user).events();
        assertThat(events).noneMatch(e -> Set.of(EXEC_REQ, VERDICT, EXEC_RESULT).contains(e.eventType()));
        assertThat(bookings.bookings(task.id())).isEmpty();
        if (mode.equals("NO_COMMON_SLOT")) {
            assertThat(report.current().agentId()).isEqualTo("SchedulerAgent");
            assertThat(events.stream()
                            .filter(e -> e.eventType() == INGEST
                                    && report.causalNodes().contains(e.id())))
                    .hasSize(2);
        }
        assertThatThrownBy(() -> traces.review(outcome.eventId(), "other")).isInstanceOf(ResponseStatusException.class);
    }
}
