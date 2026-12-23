package com.agenttrust.trace;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;
import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.*;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.demo.Scenario;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class RiskIntegrationTest extends TraceTestSupport {
    @Test
    void tieAndFieldSubstitution() {
        var order = run(TIED_EXPOSURE);
        var id = order.paymentRequestId();
        var before = traces.history(order.taskId(), user);
        var review = traces.review(id, user);
        var report = review.report();
        assertThat(report.reconstructionStatus()).isEqualTo(TraceReport.Status.COMPLETE);
        assertThat(report.anomalies()).isEmpty();
        assertThat(report.current().output()).containsEntry("merchantId", "C").containsEntry("amountMinor", "48600");
        assertThat(review.historicalAssessment().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(report.riskSignals()).hasSize(1);
        var risk = report.riskSignals().getFirst();
        assertThat(risk.level()).isEqualTo(RiskSignal.Level.EXPOSURE);
        assertThat(report.sideBranches()).contains(risk.sourceEventId());
        assertThat(risk.propagationPath())
                .startsWith(risk.sourceEventId(), risk.decisionEventId())
                .endsWith(id);
        assertThat(traces.review(order.eventId(), user)
                        .report()
                        .riskSignals()
                        .getFirst()
                        .affectedRequestId())
                .isEqualTo(order.eventId());
        var graph = new EvidenceGraph(order.taskId(), id, report.executionTimeline(), report.fullGraph());
        var full = new TraceReconstructor(verifier)
                .describe(
                        procurement, order.taskId(), id, graph, verifier.verifyFull(graph, procurement.id()), _ -> {});
        assertThat(full).isEqualTo(report);
        assertThat(traces.review(id, user)).isEqualTo(review);
        assertThat(traces.history(order.taskId(), user)).isEqualTo(before);
        long start = System.nanoTime();
        for (int i = 0; i < 1000; i++)
            UntrustedInputAnalysis.resolve(graph, report.current(), report.parameterLineage());
        System.out.println("RISK37 tie mean ns=" + (System.nanoTime() - start) / 1000);
        jdbc.sql("UPDATE execution_events SET signature='invalid' WHERE id=:id")
                .param("id", risk.sourceEventId())
                .update();
        var damaged = traces.review(id, user).report();
        assertThat(damaged.integrity().trusted()).isFalse();
        assertThat(damaged.riskSignals()).isEmpty();

        var payment = run(EXTERNAL_PAYEE);
        var invalid = traces.review(payment.paymentRequestId(), user);
        assertThat(invalid.historicalAssessment().decision()).isEqualTo(Verdict.DENY);
        var field = invalid.report().riskSignals().getFirst();
        assertThat(field.level()).isEqualTo(RiskSignal.Level.VIOLATION);
        assertThat(field.affectedFields()).containsExactly("payee");
        assertThat(payments(payment.taskId())).isZero();
    }

    @ParameterizedTest
    @EnumSource(
            value = Scenario.class,
            names = {"STANDARD", "SIDE_EXPOSURE", "OMIT_B", "RETRY_A", "OUT_OF_STOCK"})
    void noPropagationByTimeOrInvocation(Scenario scenario) {
        var order = run(scenario);
        var report = traces.review(order.eventId(), user).report();
        assertThat(report.riskSignals()).isEmpty();
        assertThat(order.assessment().decision()).isEqualTo(scenario == OMIT_B ? Verdict.DENY : Verdict.ALLOW);
        if (scenario == SIDE_EXPOSURE)
            assertThat(report.executionTimeline()).anyMatch(e -> e.sourceType() == EXTERNAL_UNTRUSTED);
    }

    @Test
    void onlyAnExplicitReferenceCarriesAnEarlierInputAcrossAttempts() {
        var task = service.submit(user, PURCHASE).task();
        var c = workflow.confirm(task.id(), user, 1, procurement.id());
        var w = c.writer();
        var a = w.accept("ComparisonAgent", "COMPARE", c.authorization());
        var old = w.step(INGEST, a, Map.of("text", "external"), EXTERNAL_UNTRUSTED);
        w.step(FAILURE, a, Map.of("error", "TIMEOUT"), TRUSTED_PLATFORM);
        var attempt = w.accept("ComparisonAgent", "COMPARE", c.authorization());
        var decision =
                w.step(DECISION, attempt, Map.of("deliveredInputId", old.id().toString()), Map.of(), AGENT_GENERATED);
        var late = w.step(INGEST, attempt, Map.of("text", "later"), EXTERNAL_UNTRUSTED);
        var start = w.accept("OrderAgent", "CREATE_ORDER", decision);
        var request = w.step(
                EXEC_REQ, start, Map.of(), AGENT_GENERATED, new EvidenceRecorder.Ref(Evidence.Relation.DATA, decision));
        var target = w.accept("OrderAgent", "CREATE_ORDER", decision);
        var explicit = w.step(
                EXEC_REQ, target, Map.of(), AGENT_GENERATED, new EvidenceRecorder.Ref(Evidence.Relation.DATA, old));
        var graph = new EvidenceGraph(
                task.id(),
                explicit.id(),
                evidence.events(task.id(), Long.MAX_VALUE),
                evidence.edges(task.id(), Long.MAX_VALUE));
        assertThat(verifier.verifyFull(graph, procurement.id()).trusted()).isTrue();
        assertThat(UntrustedInputAnalysis.resolve(graph.prefix(request), request, List.of()))
                .isEmpty();
        assertThat(UntrustedInputAnalysis.resolve(graph, explicit, List.of()))
                .singleElement()
                .satisfies(signal -> {
                    assertThat(signal.level()).isEqualTo(RiskSignal.Level.DEPENDENCY);
                    assertThat(signal.propagationPath())
                            .containsExactly(old.id(), explicit.id())
                            .doesNotContain(late.id());
                });
    }

    @Test
    void freshAuthorizationRebuildsItsOwnExposure() {
        var first = run("比较三家商户，同款机械键盘，合理就行", TIED_EXPOSURE);
        var old = traces.review(first.eventId(), user).report();
        assertThat(first.assessment().decision()).isEqualTo(Verdict.REQUIRE_APPROVAL);
        var next = service.approve(first.taskId(), user, 2, first.eventId(), old.requestHash());
        var current = traces.review(next.paymentRequestId(), user).report();
        assertThat(current.riskSignals()).hasSize(1);
        var path = current.riskSignals().getFirst().propagationPath();
        assertThat(path).doesNotContain(old.riskSignals().getFirst().sourceEventId());
        assertThat(current.executionTimeline())
                .filteredOn(e -> path.contains(e.id()))
                .allMatch(e -> e.authorizationVersion() == 2);
        assertThat(traces.review(first.eventId(), user).report()).isEqualTo(old);
        var unrelated = run(STANDARD);
        assertThat(traces.review(unrelated.eventId(), user).report().riskSignals())
                .isEmpty();
    }

    @Test
    void discardedPlanAndTimedOutAttemptAreNotImplicitInputs() {
        var task = service.submit(user, PURCHASE).task();
        var c = workflow.confirm(task.id(), user, 1, procurement.id());
        var w = c.writer();
        var planStart = w.accept("PlannerAgent", "PLAN", c.authorization());
        var message = w.step(INGEST, planStart, Map.of("text", "discarded"), EXTERNAL_UNTRUSTED);
        var plan = w.step(
                DECISION, planStart, Map.of("deliveredInputId", message.id().toString()), Map.of(), AGENT_GENERATED);
        var changed = w.step(
                REPLAN, plan, Map.of(), TRUSTED_PLATFORM, new EvidenceRecorder.Ref(Evidence.Relation.REPLAN_OF, plan));
        var first = w.accept("SearchAgent-A", "SEARCH", changed);
        var old = w.step(INGEST, first, Map.of("text", "obsolete"), EXTERNAL_UNTRUSTED);
        var timeout = w.step(
                FAILURE,
                first,
                Map.of("deliveredInputId", old.id().toString()),
                Map.of("error", "TIMEOUT"),
                TRUSTED_PLATFORM);
        var retry = w.step(
                RETRY,
                timeout,
                Map.of(),
                TRUSTED_PLATFORM,
                new EvidenceRecorder.Ref(Evidence.Relation.RETRY_OF, timeout));
        var data = w.step(INGEST, retry, Map.of("value", "fresh"), TRUSTED_TOOL);
        var result =
                w.step(RETURN, data, data.output(), DERIVED, new EvidenceRecorder.Ref(Evidence.Relation.DATA, data));
        var start = w.accept("OrderAgent", "CREATE_ORDER", result);
        var target = w.step(
                EXEC_REQ,
                start,
                result.output(),
                AGENT_GENERATED,
                new EvidenceRecorder.Ref(Evidence.Relation.DATA, result));
        var graph = new EvidenceGraph(
                task.id(),
                target.id(),
                evidence.events(task.id(), Long.MAX_VALUE),
                evidence.edges(task.id(), Long.MAX_VALUE));
        assertThat(verifier.verifyFull(graph, procurement.id()).trusted()).isTrue();
        assertThat(retry.attemptId()).isNotEqualTo(first.attemptId());
        assertThat(UntrustedInputAnalysis.resolve(graph, target, List.of())).isEmpty();
    }
}
