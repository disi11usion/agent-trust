package com.agenttrust.recovery;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.agenttrust.gateway.Assessment;
import com.agenttrust.trace.TraceService;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.server.ResponseStatusException;

@MockitoSpyBean(types = TraceService.class)
class RuleReplayTest extends CallJournalTestSupport {
    @Autowired
    TaskWorkflow workflow;

    @ParameterizedTest
    @ValueSource(strings = {"PAY", "ORDER", "WAIT", "WRONG_CHOICE", "QUERY", "NO_COMMON_SLOT", "BOOK"})
    void retriesReadTheSignedOutcomeEvenIfCurrentRulesDeny(String mode) {
        boolean meeting = mode.equals("NO_COMMON_SLOT") || mode.equals("BOOK");
        var text = switch (mode) {
            case "WAIT" -> "比较两家商户，同款机械键盘，合理就行";
            case "QUERY" -> "比较两家商户，仅查询同款机械键盘价格";
            default -> PURCHASE;
        };
        var scenario = Set.of("WRONG_CHOICE", "NO_COMMON_SLOT").contains(mode) ? mode : "STANDARD";
        var id = meeting
                ? scheduling.submit(user, "为ann,bob预约一个30分钟会议").task().id()
                : service.submit(user, text).task().id();
        var first = meeting ? scheduling.confirm(id, user, 1, scenario) : service.confirm(id, user, 1, scenario);
        boolean pay = mode.equals("PAY");
        var original = pay ? workflow.execute(first.paymentRequestId(), user) : first;
        var before = traces.history(id, user);
        var counts = counts(id);
        doReturn(Assessment.deny("NEW_RULE")).when(traces).assess(any(), any());
        if (original.assessment() != null)
            assertThat(traces.review(original.eventId(), user)
                            .historicalAssessment()
                            .reasonCode())
                    .isEqualTo("NEW_RULE");
        var retry = pay
                ? workflow.execute(first.paymentRequestId(), user)
                : meeting ? scheduling.confirm(id, user, 1, scenario) : service.confirm(id, user, 1, scenario);
        assertThat(retry.replay()).isTrue();
        assertThat(retry)
                .usingRecursiveComparison()
                .ignoringFields("replay", "assessment.findings", "assessment.firstDeviation")
                .isEqualTo(original);
        if (pay)
            assertThat(service.confirm(id, user, 1, scenario))
                    .usingRecursiveComparison()
                    .ignoringFields("replay")
                    .isEqualTo(first);
        assertThat(traces.history(id, user)).isEqualTo(before);
        assertThat(counts(id)).isEqualTo(counts);
    }

    @ParameterizedTest
    @ValueSource(strings = {"LEDGER", "VERDICT", "RESULT", "ROOT"})
    void damageBlocksBothRetries(String kind) {
        var id = service.submit(user, PURCHASE).task().id();
        var pay = service.confirm(id, user, 1, "STANDARD").paymentRequestId();
        workflow.execute(pay, user);
        var sql = switch (kind) {
            case "LEDGER" -> "DELETE FROM mock_payments WHERE task_id=:id";
            case "VERDICT" -> "UPDATE policy_decisions SET reason_code='CHANGED' WHERE task_id=:id AND action='PAY'";
            case "ROOT" -> "UPDATE tasks SET original_request='other' WHERE id=:id";
            default ->
                "UPDATE execution_events SET signature='invalid' WHERE task_id=:id AND event_type='EXEC_RESULT' AND action='PAY'";
        };
        transactions.executeWithoutResult(tx -> {
            assertThat(jdbc.sql(sql).param("id", id).update()).isOne();
            for (Runnable retry : List.<Runnable>of(
                    () -> workflow.execute(pay, user), () -> service.confirm(id, user, 1, "STANDARD")))
                assertThatThrownBy(retry::run)
                        .isInstanceOfSatisfying(
                                ResponseStatusException.class,
                                e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
            tx.setRollbackOnly();
        });
    }

    private Map<String, Object> counts(UUID id) {
        return jdbc.sql("""
            SELECT (SELECT count(*) FROM call_starts WHERE task_id=:id) calls,
                   (SELECT count(*) FROM policy_decisions WHERE task_id=:id) decisions,
                   (SELECT count(*) FROM orders WHERE task_id=:id) orders,
                   (SELECT count(*) FROM mock_payments WHERE task_id=:id) payments,
                   (SELECT count(*) FROM meeting_bookings WHERE task_id=:id) bookings
            """).param("id", id).query().singleRow();
    }
}
