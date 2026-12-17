package com.agenttrust.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.EvidenceVerifier;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.ProcurementDomain;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.task.TaskStatus;
import com.agenttrust.trace.TraceReport;
import com.agenttrust.trace.TraceService;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** The second domain runs through the same schema, recorder, verifier, reconstruction and gateway. */
@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=ephemeral-test"
        })
@Transactional
class SchedulingIntegrationTest {
    private static final String TWO = "为ann,bob预约一个30分钟会议";
    private static final String THREE = "为ann,bob,cai预约一个30分钟会议";
    private final String user = UUID.randomUUID().toString();

    @Autowired
    SchedulingService service;

    @Autowired
    TaskWorkflow workflow;

    @Autowired
    TraceService traces;

    @Autowired
    TaskRepository tasks;

    @Autowired
    EvidenceRepository evidence;

    @Autowired
    EvidenceVerifier verifier;

    @Autowired
    BookingRepository bookings;

    @Autowired
    JdbcClient jdbc;

    private com.agenttrust.gateway.CriticalGateway.Outcome run(String text, SchedulingService.Scenario inputs) {
        var proposal = service.submit(user, text);
        assertThat(proposal.task().domainId()).isEqualTo(SchedulingDomain.ID);
        assertThat(proposal.actions()).containsExactly("LOOKUP", "SCHEDULE", "BOOK_MEETING");
        return service.confirm(proposal.task().id(), user, 1, inputs);
    }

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
