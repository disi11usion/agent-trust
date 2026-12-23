package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.demo.Scenario;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class TraceIntegrationTest extends TraceTestSupport {
    @Test
    void sameCommandDifferentCausalEvidence() {
        var allowed = run(STANDARD);
        var denied = run(WRONG_CHOICE);
        var previewA = traces.review(allowed.eventId(), user).requestPreview();
        var previewB = traces.review(denied.eventId(), user).requestPreview();
        var fieldsA = new java.util.HashMap<>(previewA);
        var fieldsB = new java.util.HashMap<>(previewB);
        assertThat(fieldsA.remove("upstreamDecision")).isEqualTo("ALLOW");
        assertThat(fieldsB.remove("upstreamDecision")).isEqualTo("DENY");
        assertThat(fieldsA).hasSize(6).isEqualTo(fieldsB);
        var good = traces.review(allowed.eventId(), user).report();
        var bad = traces.review(denied.eventId(), user).report();
        assertThat(good.current().output()).isEqualTo(bad.current().output());
        assertThat(good.current().output().get("amountMinor")).isEqualTo("48600");
        assertThat(allowed.assessment().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(denied.assessment().reasonCode()).isEqualTo("NOT_LOWEST");
        assertThat(bad.integrity().trusted()).isTrue();
        assertThat(bad.businessCompleteness()).isTrue();
        assertThat(bad.executionTimeline())
                .anyMatch(e -> e.id().equals(denied.assessment().firstDeviation())
                        && e.agentId().equals("ComparisonAgent")
                        && e.eventType() == Evidence.Kind.DECISION);
        var wrong = denied.assessment().findings().getFirst();
        assertThat(wrong).extracting("agentId").isEqualTo("ComparisonAgent");
        assertThat(wrong).extracting("affectedFields").asString().contains("amountMinor");
        assertThat(wrong)
                .extracting("evidenceIds")
                .asString()
                .contains(wrong.eventId().toString());
        assertThat(denied.paymentRequestId()).isNull();
        assertThat(jdbc.sql("SELECT count(*) FROM orders WHERE task_id=:task")
                        .param("task", denied.taskId())
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    void validSignedSideBranchIsNotACompleteComparison() {
        var outcome = run(OMIT_B);
        var report = traces.review(outcome.eventId(), user).report();
        assertThat(report.integrity().trusted()).isTrue();
        assertThat(report.missingEvidence()).containsExactly("DECISION_INPUT:B");
        assertThat(report.sideBranches()).isNotEmpty();
        assertThat(report.executionTimeline())
                .anyMatch(e -> report.sideBranches().contains(e.id())
                        && e.agentId().equals("SearchAgent-B")
                        && "45900".equals(e.output().get("amountMinor")));
        assertThat(outcome.assessment().decision()).isEqualTo(Verdict.DENY);
    }

    @Test
    void missingQuoteIsNotAnOmittedQuote() {
        var result = run(MISSING_B);
        assertThat(traces.review(result.eventId(), user).report().missingEvidence())
                .containsExactly("QUOTE:B");
        assertThat(result.assessment().decision()).isEqualTo(Verdict.DENY);
        assertThat(result.assessment().firstDeviation()).isNull();
    }

    @ParameterizedTest
    @EnumSource(
            value = Scenario.class,
            names = {"STANDARD", "RETRY_A", "OUT_OF_STOCK"})
    void rebuildsPaymentAndLineageWithoutSideEffects(Scenario inputs) {
        var result = run(inputs);
        var request = result.paymentRequestId();
        var before = traces.review(request, user).report();
        assertThat(before.reconstructionStatus()).isEqualTo(TraceReport.Status.COMPLETE);
        assertThat(before.parameterLineage())
                .anyMatch(p -> p.field().equals("amountMinor")
                        && p.sources().size() == 3
                        && p.verification() == TraceReport.Verification.VERIFIED);
        if (inputs == RETRY_A) assertThat(before.retryHistory()).hasSize(2);
        if (inputs == OUT_OF_STOCK) {
            var trigger = before.retryHistory().getFirst();
            assertThat(before.causalGraph())
                    .anyMatch(edge -> edge.kind() == Evidence.Relation.DATA
                            && edge.upstreamId().equals(trigger));
        }
        assertThat(payments(result.taskId())).isZero();
        var first = workflow.execute(request, user);
        assertThat(first.receipt()).isNotNull();
        assertThat(workflow.execute(request, user).receipt()).isEqualTo(first.receipt());
        var after = traces.review(request, user);
        assertThat(after.report()).isEqualTo(before);
        assertThat(after.recordedDecision().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(payments(result.taskId())).isOne();
    }

    @ParameterizedTest
    @EnumSource(
            value = Scenario.class,
            names = {"EXTERNAL_PAYEE", "PRICE_UP", "PRICE_DOWN"})
    void unverifiedOrChangedPaymentIsBlocked(Scenario inputs) {
        var result = run(inputs);
        var payment = workflow.execute(result.paymentRequestId(), user);
        assertThat(payment.assessment().findings().getFirst())
                .extracting("affectedFields")
                .isEqualTo(List.of(inputs == EXTERNAL_PAYEE ? "payee" : "amountMinor"));
        assertThat(payment.assessment().decision()).isEqualTo(Verdict.DENY);
        assertThat(payment.assessment().firstDeviation()).isEqualTo(result.paymentRequestId());
        assertThat(payments(result.taskId())).isZero();
    }

    @Test
    void revocationDoesNotChangeTheHistoricalSnapshot() {
        var outcome = run(STANDARD);
        workflow.revoke(outcome.taskId(), user, 1);
        var review = traces.review(outcome.paymentRequestId(), user);
        assertThat(review.authorizationActiveNow()).isFalse();
        assertThat(review.historicalAssessment().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(workflow.execute(outcome.paymentRequestId(), user)
                        .assessment()
                        .decision())
                .isEqualTo(Verdict.DENY);
        assertThat(payments(outcome.taskId())).isZero();
    }

    @Test
    void rejectsLowBudgetAtOrder() {
        var proposal = service.submit(user, "比较两家商户，购买最低价的同款机械键盘，预算400元");
        var result = service.confirm(proposal.task().id(), user, proposal.version(), STANDARD);
        assertThat(result.assessment().reasonCode()).isEqualTo("BUDGET");
        assertThat(result.paymentRequestId()).isNull();
    }
}
