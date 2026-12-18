package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.domain.DomainRegistry;
import com.agenttrust.evidence.CallJournal;
import com.agenttrust.evidence.Canonical;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.EvidenceVerifier;
import com.agenttrust.evidence.PlatformKeys;
import com.agenttrust.gateway.DecisionRepository;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.procurement.ProcurementDomain;
import com.agenttrust.shared.Telemetry;
import com.agenttrust.task.TaskRepository;
import java.util.*;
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
    CallJournal journal;

    @Autowired
    PlatformKeys keys;

    @Autowired
    EvidenceVerifier verifier;

    @Test
    void legacyReplanDoesNotInferTriggerFromAdjacency() {
        var task = service.submit(user, PURCHASE).task();
        var grant = authorizations.authorize(task, 1, procurement.intent(PURCHASE));
        var writer = new EvidenceRecorder(
                evidence, journal, keys, procurement.evidenceProfile(), task.id(), evidence.events(task.id(), 1));
        var auth = writer.authorize(
                grant.id(),
                grant.version(),
                procurement.authorizationScope(PURCHASE, procurement.intent(PURCHASE), grant, null));
        var plan = writer.step(
                Evidence.Kind.DECISION,
                writer.accept("PlannerAgent", "PLAN", auth),
                Map.of("sources", "A,B,C"),
                Evidence.Source.AGENT_GENERATED);
        writer.step(
                Evidence.Kind.FAILURE,
                writer.accept("SearchAgent-A", "SEARCH", plan),
                Map.of("error", "NO_STOCK"),
                Evidence.Source.TRUSTED_TOOL);
        var replan = writer.step(
                Evidence.Kind.REPLAN,
                plan,
                Map.of("sources", "A,B,C", "reason", "NO_STOCK"),
                Evidence.Source.TRUSTED_PLATFORM,
                new EvidenceRecorder.Ref(Evidence.Relation.REPLAN_OF, plan));
        var graph = new EvidenceGraph(
                task.id(),
                replan.id(),
                evidence.events(task.id(), Long.MAX_VALUE),
                evidence.edges(task.id(), Long.MAX_VALUE));
        assertThat(verifier.verify(graph, ProcurementDomain.ID).trusted()).isTrue();
        graph.trace(replan.id());
        var missing = new ArrayList<String>();
        procurement.checkEvidence(graph, auth, missing, new ArrayList<>());
        assertThat(missing).contains("VALID_REPLAN_TRIGGER");
        assertThat(graph.ancestors)
                .doesNotContain(graph.timeline.get(graph.timeline.size() - 2).id());
    }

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
        var validator = new EvidenceVerifier(signer);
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

    @Test
    void originalSchemaStillRoundTripsWithoutSigningOnRead() {
        var task = tasks.create(user, PURCHASE, ProcurementDomain.ID);
        authorizations.appendIntent(task.id(), 1, procurement.intent(PURCHASE));
        var id = UUID.randomUUID();
        var root = new Evidence(
                id,
                task.id(),
                id,
                1,
                Evidence.Kind.ROOT,
                "User",
                null,
                UUID.randomUUID(),
                null,
                null,
                null,
                "SUBMIT",
                Map.of(),
                Map.of("user", user, "request", PURCHASE),
                Evidence.Source.TRUSTED_PLATFORM,
                "SUCCESS",
                java.time.Instant.parse("2026-12-16T00:00:00Z"),
                1,
                null,
                null,
                null,
                null);
        var hash = root.digest(List.of(), Map.of());
        var prefix = Canonical.hash("history", null, hash);
        var signed = root.sealed(
                hash,
                prefix,
                keys.keyId,
                keys.sign(root.checkpoint(hash, prefix, null, keys.keyId, ProcurementDomain.ID)));
        evidence.append(signed, List.of());
        var old = evidence.events(task.id(), 1);
        assertThat(old).containsExactly(signed);
        assertThat(verifier.verify(new EvidenceGraph(task.id(), id, old, List.of()), ProcurementDomain.ID)
                        .trusted())
                .isTrue();
        assertThatThrownBy(() ->
                        new EvidenceRecorder(evidence, journal, keys, procurement.evidenceProfile(), task.id(), old))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(evidence.events(task.id(), Long.MAX_VALUE)).containsExactly(signed);
    }
}
