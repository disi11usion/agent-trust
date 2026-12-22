package com.agenttrust.recovery;

import static org.assertj.core.api.Assertions.*;

import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class RejectionIntegrationTest extends CallJournalTestSupport {
    @Autowired
    TaskWorkflow workflow;

    static final String QUERY = "比较三家商户，仅查询同款机械键盘价格";

    UUID submit() {
        return service.submit(user, QUERY).task().id();
    }

    void pay(UUID id) {
        transactions.executeWithoutResult(tx -> {
            var c = workflow.confirm(id, user, 1, "procurement-v1");
            c.writer().accept("PaymentAgent", "PAY", c.authorization(), Map.of("amountMinor", "48600"));
        });
    }

    @Test
    void rollbackPreservesOnlyTheObservation() {
        var id = submit();
        assertThatThrownBy(() -> pay(id)).isInstanceOf(IllegalStateException.class);
        assertThat(history.calls(id, user)).isEmpty();
        assertThat(ledger.orders(id)).isEmpty();
        assertThat(ledger.payments(id)).isEmpty();
        assertThat(traces.history(id, user).events()).hasSize(1);
        var row = history.rejections(id, user).getFirst();
        assertThatThrownBy(() -> jdbc.sql("""
            INSERT INTO rejected_attempts SELECT * FROM rejected_attempts WHERE task_id=:id
            """).param("id", id).update())
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(row.attempt().reasonCode()).isEqualTo("ACTION_OUTSIDE_AUTHORIZATION");
        assertThat(row.callerStatus()).isEqualTo("UNKNOWN");
        assertThat(row.authorizationStatus()).isEqualTo("UNKNOWN");
        assertThatThrownBy(() -> history.rejections(id, "another"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void queryResultAndRejectionCanCoexist() {
        var id = submit();
        var result = service.confirm(id, user, 1, "ATTEMPT_PAY");
        assertThat(result.paymentRequestId()).isNull();
        var row = history.rejections(id, user).getFirst();
        assertThat(row.callerStatus()).isEqualTo("VERIFIED");
        assertThat(row.authorizationStatus()).isEqualTo("VERIFIED");
        assertThat(row.attempt().callerEventId()).isEqualTo(result.eventId());
        assertThat(ledger.orders(id)).isEmpty();
        assertThat(ledger.payments(id)).isEmpty();
        var purchase = service.submit(user, PURCHASE).task().id();
        service.confirm(purchase, user, 1, "STANDARD");
        assertThat(history.rejections(purchase, user)).isEmpty();
    }

    @Test
    void contextRoleAndDelegation() {
        var id = submit();
        transactions.executeWithoutResult(tx -> {
            var c = workflow.confirm(id, user, 1, "procurement-v1");
            var a = c.authorization();
            var planner = c.writer().accept("PlannerAgent", "PLAN", a);
            for (var caller : Arrays.asList(null, planner, a))
                assertThatThrownBy(() -> c.writer().accept("OrderAgent", "PAY", caller))
                        .isInstanceOf(com.agenttrust.evidence.RejectedAttempt.Denied.class);
            tx.setRollbackOnly();
        });
        assertThat(history.rejections(id, user))
                .extracting(r -> r.attempt().reasonCode())
                .containsExactlyInAnyOrder("INVALID_INVOCATION_CONTEXT", "INVALID_DELEGATION", "ROLE_ACTION_MISMATCH");
    }

    @Test
    void tamperAndTransplant() {
        var id = submit();
        var other = submit();
        assertThatThrownBy(() -> pay(id)).hasMessage("ACTION_OUTSIDE_AUTHORIZATION");
        for (var sql : List.of(
                "UPDATE rejected_attempts SET reason_code='INVALID_DELEGATION' WHERE task_id=:id",
                "UPDATE rejected_attempts SET agent_id='OrderAgent' WHERE task_id=:id",
                "UPDATE rejected_attempts SET action='SEARCH' WHERE task_id=:id",
                "UPDATE rejected_attempts SET task_id=:other,root_event_id=(SELECT id FROM execution_events WHERE task_id=:other AND event_no=1) WHERE task_id=:id")) {
            transactions.executeWithoutResult(tx -> {
                assertThat(jdbc.sql(sql).param("id", id).param("other", other).update())
                        .isOne();
                assertThatThrownBy(() -> history.rejections(sql.contains(":other") ? other : id, user))
                        .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
                tx.setRollbackOnly();
            });
        }
    }

    @Test
    void auditFailureIsNotARegularDenial() {
        var id = submit();
        transactions.executeWithoutResult(tx -> {
            var c = workflow.confirm(id, user, 1, "procurement-v1");
            assertThatThrownBy(() -> c.writer().accept("x".repeat(97), "PAY", c.authorization()))
                    .isInstanceOf(com.agenttrust.evidence.RejectedAttempt.AuditFailure.class);
            tx.setRollbackOnly();
        });
        assertThat(history.calls(id, user)).isEmpty();
        assertThat(ledger.payments(id)).isEmpty();
    }

    @Test
    void concurrentRejectionsWithTwoOuterConnections() throws Exception {
        var ids = java.util.stream.IntStream.range(0, 8).mapToObj(_ -> submit()).toList();
        try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var jobs = ids.stream()
                    .map(id -> workers.submit(() -> {
                        assertThatThrownBy(() -> pay(id)).hasMessage("ACTION_OUTSIDE_AUTHORIZATION");
                    }))
                    .toList();
            for (var job : jobs) job.get(10, java.util.concurrent.TimeUnit.SECONDS);
        }
        for (var id : ids) {
            assertThat(history.rejections(id, user)).hasSize(1);
            assertThat(history.calls(id, user)).isEmpty();
            assertThat(ledger.payments(id)).isEmpty();
        }
    }
}
