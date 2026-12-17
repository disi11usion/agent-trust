package com.agenttrust.trace;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.gateway.DecisionRepository;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.ProcurementService;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.task.TaskStatus;
import com.agenttrust.workflow.TaskWorkflow;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "spring.datasource.hikari.maximum-pool-size=36",
            "spring.datasource.hikari.minimum-idle=1",
            "agenttrust.keys=ephemeral-test"
        })
@Transactional
class AuthorizationIntegrationTest {
    private static final String SEARCH = "比较两家商户，仅查询同款机械键盘价格";
    private static final String AMBIGUOUS = "比较三家商户，同款机械键盘，合理就行";
    private final String user = UUID.randomUUID().toString();

    @Autowired
    ProcurementService service;

    @Autowired
    TaskWorkflow workflow;

    @Autowired
    TaskRepository tasks;

    @Autowired
    AuthorizationRepository authorizations;

    @Autowired
    DecisionRepository decisionStore;

    @Autowired
    TraceService traces;

    @Autowired
    JdbcClient jdbc;

    private CriticalGateway.Outcome run(String text, Scenario inputs) {
        var proposal = service.submit(user, text);
        assertThat(proposal.actions()).containsExactly("SEARCH", "COMPARE");
        assertThat(proposal.intent().limits()).doesNotContainKey("maxBudgetMinor");
        assertThat(traces.history(proposal.task().id(), user).proposal()).isEqualTo(proposal);
        return service.confirm(proposal.task().id(), user, proposal.version(), inputs);
    }

    private void effects(UUID task, int orders, int payments) {
        assertThat(jdbc.sql("SELECT count(*) FROM orders WHERE task_id=:task")
                        .param("task", task)
                        .query(Integer.class)
                        .single())
                .isEqualTo(orders);
        assertThat(jdbc.sql("SELECT count(*) FROM mock_payments WHERE task_id=:task")
                        .param("task", task)
                        .query(Integer.class)
                        .single())
                .isEqualTo(payments);
    }

    private CriticalGateway.Outcome approve(CriticalGateway.Outcome request) {
        var hash = traces.review(request.eventId(), user).report().requestHash();
        return service.approve(request.taskId(), user, 2, request.eventId(), hash);
    }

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
                        original.execution()));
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
