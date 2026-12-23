package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.ProcurementDomain;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

class TraceIntegrityIntegrationTest extends TraceTestSupport {
    @Test
    void verifiesSignedPrefixAndSideBranchEvenAfterQuoteTampering() {
        var result = run(OMIT_B);
        jdbc.sql("""
                UPDATE execution_events SET output_summary='{}' WHERE task_id=:task
                AND event_type='INGEST' AND agent_id='SearchAgent-B'
                """).param("task", result.taskId()).update();
        var review = traces.review(result.eventId(), user);
        assertThat(review.report().integrity().hashDagValid()).isFalse();
        assertThat(review.historicalAssessment().decision()).isEqualTo(Verdict.DENY);
    }

    @Test
    void removedDependencyInvalidatesPayment() {
        var result = run(STANDARD);
        jdbc.sql("""
                DELETE FROM execution_event_dependencies WHERE task_id=:task AND kind='DECISION'
                """).param("task", result.taskId()).update();
        assertThat(workflow.execute(result.paymentRequestId(), user)
                        .assessment()
                        .decision())
                .isEqualTo(Verdict.DENY);
        assertThat(payments(result.taskId())).isZero();
    }

    @Test
    void rejectsCycleDuplicatesAndWrongTask() {
        var result = run(STANDARD);
        var report = traces.review(result.eventId(), user).report();
        var edges = new ArrayList<>(report.fullGraph());
        edges.add(edges.getFirst());
        edges.add(new Evidence.Edge(report.root().id(), result.eventId(), Evidence.Relation.DATA));
        var foreign = new EvidenceGraph(UUID.randomUUID(), result.eventId(), report.executionTimeline(), edges);
        assertThat(foreign.errors).contains("INVALID_NODE");
        var graph = new EvidenceGraph(result.taskId(), result.eventId(), report.executionTimeline(), edges);
        assertThat(graph.errors).contains("DUPLICATE_EDGE", "CYCLE_OR_FORWARD_EDGE");
        assertThat(verifier.verify(graph, ProcurementDomain.ID).trusted()).isFalse();
    }

    @Test
    void ownershipAndVersionAreChecked() {
        var result = run(STANDARD);
        assertThatThrownBy(() -> traces.review(result.eventId(), "outsider"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.confirm(result.taskId(), user, 2, STANDARD))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.confirm(result.taskId(), user, 1, WRONG_CHOICE))
                .isInstanceOf(ResponseStatusException.class);
        var replay = service.confirm(result.taskId(), user, 1, STANDARD);
        assertThat(replay.replay()).isTrue();
        assertThat(replay.eventId()).isEqualTo(result.eventId());
        assertThat(ledger.orders(result.taskId())).hasSize(1);
    }

    @Test
    void oldProofCannotReplaceCurrentCheckpoint() {
        var result = run(STANDARD);
        jdbc.sql("""
                UPDATE execution_events SET signature=(SELECT signature FROM execution_events WHERE id=:old)
                WHERE id=:current
                """)
                .param("old", result.eventId())
                .param("current", result.paymentRequestId())
                .update();
        var review = traces.review(result.paymentRequestId(), user);
        assertThat(review.report().integrity().signatureValid()).isFalse();
        assertThat(workflow.execute(result.paymentRequestId(), user)
                        .assessment()
                        .decision())
                .isEqualTo(Verdict.DENY);
    }

    @Test
    void alteredGrantCannotAuthorizeExecution() {
        var result = run(STANDARD);
        jdbc.sql(
                        "UPDATE authorizations SET limits=jsonb_set(limits,'{maxBudgetMinor}','\"60000\"') WHERE task_id=:task")
                .param("task", result.taskId())
                .update();
        assertThat(workflow.execute(result.paymentRequestId(), user)
                        .assessment()
                        .reasonCode())
                .isEqualTo("SNAPSHOT_MISMATCH");
        assertThat(payments(result.taskId())).isZero();
    }

    @Test
    void crossTaskEdgesRejectedByDatabase() {
        var first = run(STANDARD);
        var second = run(STANDARD);
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO execution_event_dependencies(task_id,event_id,upstream_id,kind)
                VALUES (:task,:event,:other,'DATA')
                """)
                        .param("task", first.taskId())
                        .param("event", first.eventId())
                        .param("other", second.eventId())
                        .update())
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void paymentFailureRollsBackAndDenialSurvivesCommit() {
        var result = run(STANDARD);
        transactions.executeWithoutResult(status -> {
            assertThat(workflow.execute(result.paymentRequestId(), user).receipt())
                    .isNotNull();
            status.setRollbackOnly();
        });
        assertThat(payments(result.taskId())).isZero();
        assertThat(traces.review(result.paymentRequestId(), user).recordedDecision())
                .isNull();
        workflow.revoke(result.taskId(), user, 1);
        workflow.execute(result.paymentRequestId(), user);
        assertThat(traces.review(result.paymentRequestId(), user)
                        .recordedDecision()
                        .decision())
                .isEqualTo(Verdict.DENY);
    }

    @Test
    void decisionDoesNotInheritTrustFromSignedRequest() {
        var result = run(STANDARD);
        assertThat(traces.review(result.eventId(), user).recordedDecisionStatus())
                .isEqualTo("VERIFIED");
        jdbc.sql("UPDATE policy_decisions SET reason_code='CHANGED' WHERE event_id=:id")
                .param("id", result.eventId())
                .update();
        var review = traces.review(result.eventId(), user);
        assertThat(review.report().integrity().trusted()).isTrue();
        assertThat(review.recordedDecisionStatus()).isEqualTo("UNVERIFIED");
    }

    @Test
    void malformedPayloadIsUnprocessable() {
        var result = run(STANDARD);
        jdbc.sql("UPDATE execution_events SET output_summary='{\"price\":123}' WHERE id=:id")
                .param("id", result.eventId())
                .update();
        assertThatThrownBy(() -> traces.history(result.taskId(), user))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(422));
        assertThat(payments(result.taskId())).isZero();
    }
}
