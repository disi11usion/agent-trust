package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.procurement.demo.Scenario;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class EvidenceExecutionIntegrationTest extends EvidenceTestSupport {
    private static final String QUERY = "比较三家商户，仅查询同款机械键盘价格";

    @Autowired
    JdbcClient jdbc;

    @Test
    void decisionActionMismatchBreaksReconciliation() {
        var order = run(PURCHASE, STANDARD);
        jdbc.sql("UPDATE policy_decisions SET action='PAY' WHERE event_id=:id")
                .param("id", order.eventId())
                .update();
        assertThat(traces.review(order.eventId(), user).recordedDecisionStatus())
                .isEqualTo("UNVERIFIED");
        assertThat(traces.review(order.eventId(), user).execution().status()).isEqualTo(ExecutionCheck.Phase.UNKNOWN);
    }

    @ParameterizedTest
    @EnumSource(
            value = Scenario.class,
            names = {"EXTERNAL_PAYEE", "PRICE_UP", "PRICE_DOWN"})
    void blockedPaymentKeepsOrder(Scenario input) {
        var result = run(PURCHASE, input);
        var id = result.paymentRequestId();
        workflow.execute(id, user);
        var review = traces.review(id, user);
        assertThat(ledger.orders(result.taskId())).hasSize(1);
        assertThat(ledger.payments(result.taskId())).isEmpty();
        assertThat(review.execution().status()).isEqualTo(ExecutionCheck.Phase.BLOCKED);
        assertThat(review.execution().verdictId()).isNotNull();
        assertThat(review.historicalAssessment().firstDeviation()).isEqualTo(id);
        if (input == EXTERNAL_PAYEE) {
            var path = review.report().parameterPaths().get("payee");
            assertThat(path).hasSize(2).endsWith(id);
            assertThat(review.report().executionTimeline())
                    .anyMatch(e ->
                            e.id().equals(path.getFirst()) && e.sourceType() == Evidence.Source.EXTERNAL_UNTRUSTED);
            assertThat(review.report().current().input())
                    .containsEntry("payeeSource", path.getFirst().toString());
        }
    }

    @Test
    void detectsUnpairedWriteAfterDenial() {
        var query = run(QUERY, STANDARD);
        assertThat(ledger.orders(query.taskId())).isEmpty();
        var result = run(QUERY, ATTEMPT_ORDER);
        assertThat(traces.review(result.eventId(), user).execution().status()).isEqualTo(ExecutionCheck.Phase.BLOCKED);
        jdbc.sql("""
                INSERT INTO orders(task_id,authorization_version,event_id,product_id,merchant_id,amount_minor,currency,quantity)
                VALUES (:task,1,:id,'KB-1','A',48600,'CNY',1)
                """)
                .param("task", result.taskId())
                .param("id", result.eventId())
                .update();
        var damaged = traces.review(result.eventId(), user).execution();
        assertThat(damaged.gaps()).contains("UNPAIRED_ORDER");
        assertThat(damaged.status()).isEqualTo(ExecutionCheck.Phase.UNKNOWN);
    }

    @Test
    void reapprovalAndRevocationDoNotRewriteSnapshots() {
        var prior = run("比较三家商户，同款机械键盘，合理就行", REPRICE_ON_APPROVAL);
        var review = traces.review(prior.eventId(), user);
        assertThat(review.execution().status()).isEqualTo(ExecutionCheck.Phase.WAITING_APPROVAL);
        var next = service.approve(
                prior.taskId(), user, 2, prior.eventId(), review.report().requestHash());
        assertThat(traces.review(next.eventId(), user).historicalAssessment().reasonCode())
                .isEqualTo("APPROVED_PARAMETERS_CHANGED");
        assertThat(traces.review(prior.eventId(), user).report()).isEqualTo(review.report());
        var payment = run(PURCHASE, STANDARD);
        workflow.revoke(payment.taskId(), user, 1);
        workflow.execute(payment.paymentRequestId(), user);
        assertThat(traces.review(payment.paymentRequestId(), user)
                        .recordedDecision()
                        .reasonCode())
                .isEqualTo("REVOKED");
    }

    @Test
    void corruptedLedgerAndProofDoNotBecomeTrustedFacts() {
        var result = run(PURCHASE, STANDARD);
        workflow.execute(result.paymentRequestId(), user);
        jdbc.sql("UPDATE mock_payments SET idempotency_key=gen_random_uuid()::text WHERE task_id=:id")
                .param("id", result.taskId())
                .update();
        assertThat(traces.review(result.paymentRequestId(), user).execution().gaps())
                .contains("UNPAIRED_PAYMENT");
        jdbc.sql("UPDATE execution_events SET signature='broken' WHERE id=:id")
                .param("id", result.eventId())
                .update();
        var review = traces.review(result.paymentRequestId(), user);
        assertThat(review.execution().fullHistoryVerified()).isFalse();
        assertThat(review.report().parameterLineage()).isEmpty();
        assertThat(review.historicalAssessment().firstDeviation()).isNull();
    }

    @Test
    void missingOrderVerdictRecordPreventsPayment() {
        var result = run(PURCHASE, STANDARD);
        jdbc.sql("UPDATE policy_decisions SET request_hash='changed' WHERE event_id=:id")
                .param("id", result.eventId())
                .update();
        var payment = workflow.execute(result.paymentRequestId(), user);
        assertThat(payment.assessment().reasonCode()).isEqualTo("UNVERIFIED_ORDER");
        assertThat(ledger.payments(result.taskId())).isEmpty();
    }
}
