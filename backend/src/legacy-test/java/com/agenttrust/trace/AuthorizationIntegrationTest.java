package com.agenttrust.trace;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.task.TaskStatus;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.web.server.ResponseStatusException;

class AuthorizationIntegrationTest extends AuthorizationTestSupport {
    @Test
    void queryStopsAtComparison() {
        var query = run(SEARCH, STANDARD);
        var history = traces.history(query.taskId(), user);
        assertThat(history.events()).noneMatch(e -> e.eventType() == EXEC_REQ);
        assertThat(history.events().getLast().output()).containsEntry("amountMinor", "48600");
        assertThat(history.decisions()).isEmpty();
        assertThat(tasks.owned(query.taskId(), user).status()).isEqualTo(TaskStatus.COMPLETED);
        effects(query.taskId(), 0, 0);
    }

    @Test
    void queryOnlyDeniesOrderWithoutGrantingOrderPermission() {
        var result = run(SEARCH, ATTEMPT_ORDER);
        var review = traces.review(result.eventId(), user);
        assertThat(review.report().integrity().trusted()).isTrue();
        assertThat(review.report().authorization().output()).containsEntry("actions", "SEARCH,COMPARE");
        assertThat(review.report().executionTimeline())
                .anyMatch(e -> e.eventType() == DELEGATE
                        && e.agentId().equals("OrderAgent")
                        && e.output().get("effective").isEmpty());
        assertThat(jdbc.sql("""
                SELECT cardinality(effective_actions) FROM delegations WHERE task_id=:task AND agent_id='OrderAgent'
                """)
                        .param("task", result.taskId())
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(review.report().current().agentId()).isEqualTo("OrderAgent");
        assertThat(result.assessment().firstDeviation()).isEqualTo(result.eventId());
        assertThat(result.assessment().reasonCode()).isEqualTo("NOT_AUTHORIZED");
        assertThat(review.recordedDecision().decision()).isEqualTo(Verdict.DENY);
        assertThat(result.paymentRequestId()).isNull();
        assertThatThrownBy(() -> approve(result)).isInstanceOf(ResponseStatusException.class);
        effects(result.taskId(), 0, 0);
    }

    @ParameterizedTest
    @EnumSource(
            value = Scenario.class,
            names = {"MISSING_B", "OMIT_B", "WRONG_CHOICE"})
    void hardFailuresOverrideApproval(Scenario inputs) {
        var result = run(AMBIGUOUS, inputs);
        assertThat(result.assessment().decision()).isEqualTo(Verdict.DENY);
        assertThatThrownBy(() -> approve(result)).isInstanceOf(ResponseStatusException.class);
        effects(result.taskId(), 0, 0);
    }

    @Test
    void rejectsMixedConfirmationAndWrongOwner() {
        var a = run(AMBIGUOUS, STANDARD);
        var b = run(AMBIGUOUS, STANDARD);
        String hash = traces.review(a.eventId(), user).report().requestHash();
        var before = traces.history(a.taskId(), user);
        assertThatThrownBy(() -> service.approve(a.taskId(), user, 1, a.eventId(), hash))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.approve(a.taskId(), user, 2, a.eventId(), "changed"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.approve(b.taskId(), user, 2, a.eventId(), hash))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.approve(a.taskId(), "other", 2, a.eventId(), hash))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(traces.history(a.taskId(), user)).isEqualTo(before);
        effects(a.taskId(), 0, 0);
    }

    @Test
    void revokedApprovalCannotBeResumed() {
        var pending = run(AMBIGUOUS, STANDARD);
        workflow.revoke(pending.taskId(), user, 1);
        assertThat(tasks.owned(pending.taskId(), user).status()).isEqualTo(TaskStatus.CANCELLED);
        assertThatThrownBy(() -> approve(pending)).isInstanceOf(ResponseStatusException.class);
        effects(pending.taskId(), 0, 0);
    }

    @Test
    void tamperedDecisionCannotBeApproved() {
        var pending = run(AMBIGUOUS, STANDARD);
        jdbc.sql("UPDATE policy_decisions SET reason_code='ALTERED' WHERE event_id=:event")
                .param("event", pending.eventId())
                .update();
        assertThatThrownBy(() -> approve(pending)).isInstanceOf(ResponseStatusException.class);
        assertThat(authorizations.grant(pending.taskId(), 1).revoked()).isNull();
        effects(pending.taskId(), 0, 0);
    }

    @Test
    void modifiedIntentCannotBeConfirmed() {
        var task = service.submit(user, SEARCH).task();
        jdbc.sql("UPDATE user_intents SET intent_type='UNRESOLVED' WHERE task_id=:task")
                .param("task", task.id())
                .update();
        assertThatThrownBy(() -> service.confirm(task.id(), user, 1, STANDARD))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(traces.history(task.id(), user).events()).hasSize(1);
    }

    @Test
    void signedOldPaymentCannotUseANewerGrantEvenIfRevocationIsMissing() {
        var proposal = service.submit(user, "比较两家商户，购买最低价的同款机械键盘，预算500元");
        UUID task = proposal.task().id();
        var first = service.confirm(task, user, 1, STANDARD);
        authorizations.appendIntent(task, 2, proposal.intent());
        authorizations.authorize(proposal.task(), 2, proposal.intent());
        var review = traces.review(first.paymentRequestId(), user);
        assertThat(review.historicalAssessment().decision()).isEqualTo(Verdict.ALLOW);
        assertThat(review.authorizationActiveNow()).isFalse();
        assertThat(workflow.execute(first.paymentRequestId(), user).assessment().reasonCode())
                .isEqualTo("INACTIVE_GRANT");
        effects(task, 1, 0);
    }

    @Test
    void expiredGrantAndProposalAreInactive() {
        var pending = run(AMBIGUOUS, STANDARD);
        jdbc.sql("""
                UPDATE authorizations SET confirmed_at=clock_timestamp()-interval '1 hour',expires_at=clock_timestamp()
                WHERE task_id=:task
                """).param("task", pending.taskId()).update();
        assertThat(tasks.fresh(Instant.now().minusSeconds(3600))).isFalse();
        assertThat(authorizations.live(pending.taskId(), 1)).isFalse();
        assertThatThrownBy(() -> approve(pending)).isInstanceOf(ResponseStatusException.class);
        effects(pending.taskId(), 0, 0);
    }

    @Test
    void crossVersionDependencyRejectedByGraphAndDatabase() {
        var pending = run(AMBIGUOUS, STANDARD);
        var approved = approve(pending);
        var report = traces.review(approved.eventId(), user).report();
        var edges = new ArrayList<>(report.fullGraph());
        edges.add(new Evidence.Edge(approved.eventId(), pending.eventId(), Evidence.Relation.DATA));
        assertThat(new EvidenceGraph(pending.taskId(), approved.eventId(), report.executionTimeline(), edges).errors)
                .contains("VERSION_MISMATCH");
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO execution_event_dependencies(task_id,event_id,upstream_id,kind)
                VALUES (:task,:event,:old,'DATA')
                """)
                        .param("task", pending.taskId())
                        .param("event", approved.eventId())
                        .param("old", pending.eventId())
                        .update())
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
}
