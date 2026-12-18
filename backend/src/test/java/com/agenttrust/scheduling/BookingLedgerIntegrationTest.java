package com.agenttrust.scheduling;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.gateway.Verdict;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;

class BookingLedgerIntegrationTest extends SchedulingTestSupport {
    @ParameterizedTest
    @ValueSource(strings = {"deviation", "rules", "result", "row", "hash", "resource"})
    void aBrokenExecutionLinkCannotConfirmBooking(String mode) {
        var outcome = run(TWO, SchedulingService.Scenario.STANDARD);
        var statement = switch (mode) {
            case "deviation" -> "UPDATE policy_decisions SET first_deviation_event_id=event_id WHERE task_id=:task";
            case "rules" -> "UPDATE policy_decisions SET rule_results='[{}]' WHERE task_id=:task";
            case "row" -> "DELETE FROM meeting_bookings WHERE task_id=:task";
            case "hash" -> "UPDATE meeting_bookings SET idempotency_key=repeat('0',64) WHERE task_id=:task";
            case "resource" -> "UPDATE meeting_bookings SET id=gen_random_uuid() WHERE task_id=:task";
            default ->
                "UPDATE execution_events SET signature='broken' WHERE task_id=:task AND event_type='EXEC_RESULT'";
        };
        assertThat(jdbc.sql(statement).param("task", outcome.taskId()).update()).isOne();
        var review = traces.review(outcome.eventId(), user);
        assertThat(review.historicalAssessment().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(review.execution().status()).isEqualTo(ExecutionCheck.Phase.UNKNOWN);
        assertThat(review.execution().resource()).isNull();
        assertThat(review.execution().gaps()).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 1000000, 60000000})
    void shiftedBookingIsNotCommitted(int micros) {
        var outcome = run(TWO, SchedulingService.Scenario.STANDARD);
        // Model an existing nonconforming V5 row. DDL rolls back with this test.
        jdbc.sql("ALTER TABLE meeting_bookings DROP CONSTRAINT IF EXISTS booking_minute_precision")
                .update();
        assertThat(jdbc.sql("""
            UPDATE meeting_bookings SET slot_start=slot_start+:n * interval '1 microsecond',
            slot_end=slot_end+:n * interval '1 microsecond' WHERE task_id=:task
            """)
                        .param("n", micros)
                        .param("task", outcome.taskId())
                        .update())
                .isOne();
        var review = traces.review(outcome.eventId(), user);
        assertThat(review.historicalAssessment().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(review.recordedDecisionStatus()).isEqualTo("VERIFIED");
        assertThat(review.execution().status()).isEqualTo(ExecutionCheck.Phase.UNKNOWN);
        assertThat(review.execution().resource()).isNull();
        assertThat(review.execution().gaps()).contains("UNPAIRED_BOOKING");
        assertThat(review.execution()).extracting("findings").asString().contains("LEDGER_MISMATCH", "11:00", "start");
    }

    @Test
    void databaseRejectsNewFractionalBookings() {
        var outcome = run(TWO, SchedulingService.Scenario.STANDARD);
        assertThatThrownBy(() -> jdbc.sql("""
            UPDATE meeting_bookings SET slot_start=slot_start+interval '0.1 second',
            slot_end=slot_end+interval '0.1 second' WHERE task_id=:task
            """).param("task", outcome.taskId()).update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void foreignOrderCannotHideBehindVerifiedBooking() {
        var outcome = run(TWO, SchedulingService.Scenario.STANDARD);
        jdbc.sql("""
            INSERT INTO orders(task_id,event_id,authorization_version,product_id,merchant_id,amount_minor,currency,quantity)
            VALUES(:task,:event,1,'KB-1','A',100,'CNY',1)
            """)
                .param("task", outcome.taskId())
                .param("event", outcome.eventId())
                .update();
        var check = traces.review(outcome.eventId(), user).execution();
        assertThat(check.status()).isEqualTo(ExecutionCheck.Phase.UNKNOWN);
        assertThat(check.gaps()).contains("UNPAIRED_ORDER");
    }
}
