package com.agenttrust.trace;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.gateway.Verdict;
import com.agenttrust.task.TaskStatus;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

class ApprovalIntegrationTest extends AuthorizationTestSupport {
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void approvalReplacesGrantAndReconstructsIndependentVersion() {
        var pending = run(AMBIGUOUS, STANDARD);
        UUID task = pending.taskId();
        var original = traces.review(pending.eventId(), user);
        assertThat(original.historicalAssessment().decision()).isEqualTo(Verdict.REQUIRE_APPROVAL);
        assertThat(original.historicalAssessment().firstDeviation()).isNull();
        assertThat(original.recordedDecisionStatus()).isEqualTo("VERIFIED");
        assertThat(tasks.owned(task, user).status()).isEqualTo(TaskStatus.WAITING_APPROVAL);
        assertThat(pending.paymentRequestId()).isNull();
        effects(task, 0, 0);
        var approved = approve(pending);
        assertThat(approved.assessment().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(authorizations.grant(task, 1).revoked()).isNotNull();
        assertThat(authorizations.grant(task, 2).limits()).containsEntry("maxBudgetMinor", "48600");
        assertThat(authorizations.active(task, 1)).isFalse();
        assertThat(authorizations.active(task, 2)).isTrue();
        assertThat(traces.review(pending.eventId(), user))
                .isEqualTo(new TraceService.Review(
                        original.report(),
                        original.historicalAssessment(),
                        original.recordedDecision(),
                        false,
                        original.requestPreview(),
                        "VERIFIED",
                        original.execution(),
                        original.rules(),
                        original.decisionDetailsStatus()));
        var history = traces.history(task, user);
        var report = traces.review(approved.eventId(), user).report();
        assertThat(report.authorization().output())
                .containsEntry("approvedRequestHash", original.report().requestHash());
        assertThat(report.current().output())
                .isEqualTo(original.report().current().output());
        assertThat(report.requestHash()).isNotEqualTo(original.report().requestHash());
        assertThat(report.executionTimeline())
                .filteredOn(e -> report.causalNodes().contains(e.id()) && e.eventType() != ROOT)
                .allMatch(e -> e.authorizationVersion() == 2);
        assertThat(report.executionTimeline())
                .filteredOn(e -> e.eventType() == INGEST && e.authorizationVersion() == 2)
                .hasSize(3);
        assertThatThrownBy(() -> approve(pending)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> workflow.execute(pending.eventId(), user)).isInstanceOf(ResponseStatusException.class);
        assertThat(traces.history(task, user)).isEqualTo(history);
        effects(task, 1, 0);
        assertThat(workflow.execute(approved.paymentRequestId(), user).receipt())
                .isNotNull();
        effects(task, 1, 1);
    }

    @Test
    void alteredQuoteCannotBeCarriedIntoANewSignedVersion() {
        var pending = run(AMBIGUOUS, STANDARD);
        var hash = traces.review(pending.eventId(), user).report().requestHash();
        jdbc.sql("""
                UPDATE execution_events SET output_summary='{}'
                WHERE task_id=:task AND event_type='INGEST' AND agent_id='SearchAgent-B'
                """).param("task", pending.taskId()).update();
        var damaged = traces.history(pending.taskId(), user);
        assertThatThrownBy(() -> service.approve(pending.taskId(), user, 2, pending.eventId(), hash))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(traces.history(pending.taskId(), user)).isEqualTo(damaged);
        assertThat(authorizations.grant(pending.taskId(), 1).revoked()).isNull();
        effects(pending.taskId(), 0, 0);
    }

    @Test
    void cheaperReplacementStillNeedsMatchingConfirmation() {
        var pending = run(AMBIGUOUS, REPRICE_ON_APPROVAL);
        var result = approve(pending);
        var review = traces.review(result.eventId(), user);
        assertThat(review.report().integrity().trusted()).isTrue();
        assertThat(review.report().businessCompleteness()).isTrue();
        assertThat(review.report().current().output())
                .containsEntry("merchantId", "B")
                .containsEntry("amountMinor", "45900");
        assertThat(review.historicalAssessment().reasonCode()).isEqualTo("APPROVED_PARAMETERS_CHANGED");
        assertThat(review.recordedDecision().decision()).isEqualTo(Verdict.DENY);
        assertThat(result.paymentRequestId()).isNull();
        effects(pending.taskId(), 0, 0);
    }

    @Test
    void staleRevocationCannotRevokeNewGrant() {
        var result = approve(run(AMBIGUOUS, STANDARD));
        assertThatThrownBy(() -> workflow.revoke(result.taskId(), user, 1)).isInstanceOf(ResponseStatusException.class);
        assertThat(authorizations.active(result.taskId(), 2)).isTrue();
        workflow.revoke(result.taskId(), user, 2);
        assertThat(workflow.execute(result.paymentRequestId(), user)
                        .assessment()
                        .reasonCode())
                .isEqualTo("REVOKED");
        effects(result.taskId(), 1, 0);
    }

    @Test
    void approvalDoesNotOverridePaymentTampering() {
        var approved = approve(run(AMBIGUOUS, PRICE_DOWN));
        assertThat(workflow.execute(approved.paymentRequestId(), user)
                        .assessment()
                        .decision())
                .isEqualTo(Verdict.DENY);
        effects(approved.taskId(), 1, 0);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void simultaneousApprovalsReplaceOnlyOnce() throws Exception {
        var pending = run(AMBIGUOUS, STANDARD);
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> attempt = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                try {
                    assertThat(approve(pending).paymentRequestId()).isNotNull();
                    return 200;
                } catch (ResponseStatusException rejected) {
                    return rejected.getStatusCode().value();
                }
            };
            var one = pool.submit(attempt);
            var two = pool.submit(attempt);
            assertThat(List.of(one.get(10, TimeUnit.SECONDS), two.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
        assertThat(decisionStore.decisions(pending.taskId())).hasSize(2);
        effects(pending.taskId(), 1, 0);
    }
}
