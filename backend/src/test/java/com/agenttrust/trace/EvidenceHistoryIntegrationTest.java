package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.domain.DomainRegistry;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.EvidenceVerifier;
import com.agenttrust.evidence.PlatformKeys;
import com.agenttrust.gateway.DecisionRepository;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.shared.Telemetry;
import com.agenttrust.task.TaskRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;

class EvidenceHistoryIntegrationTest extends EvidenceTestSupport {
    @Autowired
    JdbcClient jdbc;

    @Autowired
    EvidenceRepository evidence;

    @Autowired
    TaskRepository tasks;

    @Autowired
    DomainRegistry domains;

    @Autowired
    AuthorizationRepository authorizations;

    @Autowired
    DecisionRepository decisionStore;

    @Autowired
    PlatformKeys keys;

    @Autowired
    com.agenttrust.evidence.HistoryAnchors anchors;

    @Autowired
    EvidenceVerifier verifier;

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"SIGNATURE", "MALFORMED", "HISTORY", "SOURCE", "EXTRA_EDGE"})
    void suffixDamageIsVisibleButDoesNotRewriteHistory(String mode) {
        var order = run(PURCHASE, STANDARD);
        var before = traces.review(order.eventId(), user);
        var id = order.paymentRequestId();
        switch (mode) {
            case "SIGNATURE" ->
                jdbc.sql("UPDATE execution_events SET signature='broken' WHERE id=:id")
                        .param("id", id)
                        .update();
            case "MALFORMED" ->
                jdbc.sql("UPDATE execution_events SET input_summary=jsonb_build_object('v',1) WHERE id=:id")
                        .param("id", id)
                        .update();
            case "HISTORY" ->
                jdbc.sql("UPDATE execution_events SET history_hash=repeat('0',64) WHERE id=:id")
                        .param("id", id)
                        .update();
            case "SOURCE" ->
                jdbc.sql("UPDATE execution_events SET source_type='UNKNOWN' WHERE id=:id")
                        .param("id", id)
                        .update();
            case "EXTRA_EDGE" ->
                jdbc.sql("""
                    INSERT INTO execution_event_dependencies(task_id,event_id,upstream_id,kind)
                    VALUES(:task,:id,:order,'DATA')
                    """)
                        .param("task", order.taskId())
                        .param("id", id)
                        .param("order", order.eventId())
                        .update();
        }
        var after = traces.review(order.eventId(), user);
        assertThat(after.report()).isEqualTo(before.report());
        assertThat(after.execution().fullHistoryVerified()).isFalse();
        assertThat(after.recordedDecisionStatus()).isEqualTo("UNVERIFIED");
        if (mode.equals("MALFORMED")) {
            assertThatThrownBy(() -> traces.review(id, user))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            error -> assertThat(error.getStatusCode().value()).isEqualTo(422));
        } else
            assertThat(traces.review(id, user).report().reconstructionStatus()).isEqualTo(TraceReport.Status.INVALID);
    }

    @Test
    void historicalReviewLoadsAndVerifiesEachRecordOnce() {
        var result = run(PURCHASE, STANDARD);
        workflow.execute(result.paymentRequestId(), user);
        EvidenceRepository target = org.springframework.test.util.AopTestUtils.getUltimateTargetObject(evidence);
        var store = org.mockito.Mockito.spy(target);
        var signer = org.mockito.Mockito.spy(keys);
        var validator = new EvidenceVerifier(signer, anchors);
        var reader = new TraceService(
                tasks,
                authorizations,
                decisionStore,
                domains,
                store,
                new TraceReconstructor(validator),
                validator,
                new Telemetry(false, 0));
        var review = reader.review(result.eventId(), user);
        assertThat(review.execution().status()).isEqualTo(ExecutionCheck.Phase.COMMITTED);
        org.mockito.Mockito.verify(store).events(result.taskId(), Long.MAX_VALUE);
        org.mockito.Mockito.verify(store).edges(result.taskId(), Long.MAX_VALUE);
        org.mockito.Mockito.verifyNoMoreInteractions(store);
        org.mockito.Mockito.verify(
                        signer,
                        org.mockito.Mockito.times(
                                traces.history(result.taskId(), user).events().size()))
                .verify(
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString());
        org.mockito.Mockito.verifyNoMoreInteractions(signer);
    }
}
