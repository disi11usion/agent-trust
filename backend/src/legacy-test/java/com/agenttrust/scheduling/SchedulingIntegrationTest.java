package com.agenttrust.scheduling;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.ProcurementDomain;
import com.agenttrust.task.TaskStatus;
import com.agenttrust.trace.TraceReport;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.server.ResponseStatusException;

class SchedulingIntegrationTest extends SchedulingTestSupport {
    @Test
    void booksEarliestCommonSlotThroughTheSharedGateway() {
        var outcome = run(TWO, SchedulingService.Scenario.STANDARD);
        assertThat(outcome.assessment().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(outcome.paymentRequestId()).isNull();
        assertThat(tasks.owned(outcome.taskId(), user).status()).isEqualTo(TaskStatus.COMPLETED);

        var review = traces.review(outcome.eventId(), user);
        var report = review.report();
        assertThat(report.reconstructionStatus()).isEqualTo(TraceReport.Status.COMPLETE);
        assertThat(report.current().output()).containsEntry("start", "11:00").containsEntry("end", "11:30");
        assertThat(review.requestPreview())
                .containsEntry("attendees", "ann,bob")
                .containsEntry("upstreamDecision", "ALLOW");
        assertThat(review.execution().status()).isEqualTo(ExecutionCheck.Phase.COMMITTED);
        assertThat(review.execution().resource()).isEqualTo(outcome.receipt());
        assertThat(review.recordedDecisionStatus()).isEqualTo("VERIFIED");
        assertThat(report.parameterPaths().get("start")).hasSizeGreaterThanOrEqualTo(4);
        assertThat(bookings.bookings(outcome.taskId())).hasSize(1);
    }

    @Test
    void omittedAttendeeIsAFindingEvenThoughEverySignatureIsValid() {
        var outcome = run(THREE, SchedulingService.Scenario.OMIT_LAST_ATTENDEE);
        assertThat(outcome.assessment().decision()).isEqualTo(Verdict.DENY);
        var report = traces.review(outcome.eventId(), user).report();
        assertThat(report.integrity().trusted()).isTrue();
        assertThat(report.missingEvidence()).contains("DECISION_INPUT:cai");
        assertThat(report.anomalies())
                .extracting(TraceReport.Finding::code)
                .contains("OMITTED_ATTENDEE", "SLOT_CONFLICT");
        assertThat(bookings.bookings(outcome.taskId())).isEmpty();
        assertThat(tasks.owned(outcome.taskId(), user).status()).isEqualTo(TaskStatus.DENIED);
    }

    @Test
    void laterSlotIsDeniedAsNotEarliest() {
        var outcome = run(TWO, SchedulingService.Scenario.LATE_SLOT);
        assertThat(outcome.assessment().reasonCode()).isEqualTo("NOT_EARLIEST");
        assertThat(bookings.bookings(outcome.taskId())).isEmpty();
    }

    @Test
    void tracesBothBusyListsAndDuration() {
        var report = traces.review(run(TWO, SchedulingService.Scenario.STANDARD).eventId(), user)
                .report();
        var path = report.parameterPaths().get("start");
        var events = report.executionTimeline().stream()
                .filter(e -> path.contains(e.id()))
                .toList();
        assertThat(events.stream().filter(e -> e.eventType() != AUTHORIZE).map(Evidence::eventType))
                .containsExactly(INGEST, RETURN, INGEST, RETURN, DECISION, RETURN, EXEC_REQ);
        for (var hop : report.parameterLineage()) {
            var e = events.stream()
                    .filter(v -> v.id().equals(hop.eventId()))
                    .findFirst()
                    .orElseThrow();
            if (hop.field().equals("busy")) {
                assertThat(hop.sources())
                        .containsExactly(new TraceReport.Origin(
                                e.parentEventId(), "busy", e.output().get("busy"), TRUSTED_TOOL));
            }
            if (e.eventType() == DECISION && hop.field().equals("start"))
                assertThat(hop.sources().stream()
                                .filter(o -> o.field().equals("busy"))
                                .map(TraceReport.Origin::eventId))
                        .containsExactlyInAnyOrderElementsOf(events.stream()
                                .filter(v -> v.action().equals("LOOKUP") && v.eventType() == RETURN)
                                .map(Evidence::id)
                                .toList());
            if (e.eventType() == DECISION && hop.field().equals("end"))
                assertThat(hop.sources())
                        .extracting(TraceReport.Origin::field)
                        .containsExactly("start", "durationMinutes");
        }
        for (String name : List.of("end", "attendees", "durationMinutes"))
            assertThat(report.parameterPaths().get(name))
                    .contains(report.authorization().id());
        assertThat(report.parameterPaths().get("end")).containsAll(path);
        var chosen = events.stream()
                .filter(e -> e.eventType() == DECISION)
                .findFirst()
                .orElseThrow();
        var scheduled = events.stream()
                .filter(e -> e.eventType() == RETURN && e.action().equals("SCHEDULE"))
                .findFirst()
                .orElseThrow();
        for (String field : SchedulingDomain.REQUEST_FIELDS) {
            assertThat(report.parameterLineage())
                    .anyMatch(h -> h.eventId().equals(report.currentEventId())
                            && h.field().equals(field)
                            && h.sources()
                                    .equals(List.of(new TraceReport.Origin(
                                            scheduled.id(),
                                            field,
                                            scheduled.output().get(field),
                                            DERIVED))));
            assertThat(report.parameterLineage())
                    .anyMatch(h -> h.eventId().equals(scheduled.id())
                            && h.field().equals(field)
                            && h.sources()
                                    .equals(List.of(new TraceReport.Origin(
                                            chosen.id(), field, chosen.output().get(field), AGENT_GENERATED))));
        }
    }

    @Test
    void domainIdIsBoundIntoEverySignature() {
        var outcome = run(TWO, SchedulingService.Scenario.STANDARD);
        var events = evidence.events(outcome.taskId(), Long.MAX_VALUE);
        var graph = new EvidenceGraph(
                outcome.taskId(), outcome.eventId(), events, evidence.edges(outcome.taskId(), Long.MAX_VALUE));
        assertThat(verifier.verify(graph, SchedulingDomain.ID).trusted()).isTrue();
        assertThat(verifier.verify(graph, ProcurementDomain.ID).trusted()).isFalse();
        // Relabelling the task cannot move its evidence under another domain's rules.
        assertThatThrownBy(() -> jdbc.sql("UPDATE tasks SET domain_id='procurement-v1' WHERE id=:task")
                        .param("task", outcome.taskId())
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void schedulingGrantCannotCarryProcurementActions() {
        var task = service.submit(user, TWO).task();
        assertThatThrownBy(() -> jdbc.sql("""
                        INSERT INTO authorizations(task_id,user_id,domain_id,version,intent_version,allowed_actions,
                                                   limits,expires_at)
                        SELECT task_id,:user,domain_id,1,1,ARRAY['LOOKUP','PAY'],limits,now()+interval '1 hour'
                        FROM user_intents WHERE task_id=:task
                        """)
                        .param("task", task.id())
                        .param("user", user)
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void unsupportedTextAndWrongDomainAreRejected() {
        assertThatThrownBy(() -> service.submit(user, "为ann预约一个30分钟会议")).isInstanceOf(ResponseStatusException.class);
        var procurement = workflow.submit(user, "比较两家商户，购买最低价的同款机械键盘，预算500元", ProcurementDomain.ID);
        assertThatThrownBy(() -> service.confirm(procurement.task().id(), user, 1, SchedulingService.Scenario.STANDARD))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(tasks.owned(procurement.task().id(), user).status()).isEqualTo(TaskStatus.PENDING_CONFIRMATION);
    }
}
