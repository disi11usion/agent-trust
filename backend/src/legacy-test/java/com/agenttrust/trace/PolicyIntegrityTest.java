package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.domain.RulesVersion;
import com.agenttrust.gateway.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;

class PolicyIntegrityTest extends TraceTestSupport {
    @ParameterizedTest
    @ValueSource(strings = {"CODE", "DEVIATION", "EXTRA", "MALFORMED"})
    void aTrustedGraphDoesNotHideEditedDetails(String damage) {
        var order = run(WRONG_CHOICE);
        var original = traces.review(order.eventId(), user);
        assertThat(original.rules().status()).isEqualTo(RulesVersion.Status.MATCH);
        assertThat(original.decisionDetailsStatus()).isEqualTo(Decision.DetailStatus.VERIFIED);
        assertThat(original.recordedFindings())
                .isEqualTo(order.assessment().findings())
                .isNotEmpty();
        var sql = switch (damage) {
            case "DEVIATION" -> "UPDATE policy_decisions SET first_deviation_event_id=null WHERE event_id=:id";
            case "CODE" ->
                "UPDATE policy_decisions SET rule_results=jsonb_set(rule_results,'{0,code}',to_jsonb('fake'::text)) WHERE event_id=:id";
            case "EXTRA" ->
                "UPDATE policy_decisions SET rule_results=jsonb_set(rule_results,'{0,more}','true') WHERE event_id=:id";
            default -> "UPDATE policy_decisions SET rule_results='[null]' WHERE event_id=:id";
        };
        assertThat(jdbc.sql(sql).param("id", order.eventId()).update()).isOne();
        var damaged = traces.review(order.eventId(), user);
        assertThat(damaged.report().integrity().trusted()).isTrue();
        assertThat(damaged.recordedDecisionStatus()).isEqualTo("UNVERIFIED");
        assertThat(damaged.decisionDetailsStatus()).isEqualTo(Decision.DetailStatus.MISMATCH);
        assertThat(damaged.recordedFindings()).isEmpty();
        assertThat(damaged.execution().status()).isEqualTo(ExecutionCheck.Phase.UNKNOWN);
        assertThatThrownBy(() -> service.confirm(order.taskId(), user, 1, WRONG_CHOICE))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void editedRootInvalidatesTheWholeProof() {
        var order = run(STANDARD);
        assertThat(jdbc.sql("""
            UPDATE execution_events SET output_summary=jsonb_set(output_summary,'{rulesVersion}',to_jsonb('future'::text))
            WHERE task_id=:task AND event_type='ROOT'
            """).param("task", order.taskId()).update()).isOne();
        var damaged = traces.review(order.eventId(), user);
        assertThat(damaged.report().integrity().trusted()).isFalse();
        assertThat(damaged.rules().status()).isEqualTo(RulesVersion.Status.UNVERIFIED);
        assertThat(damaged.decisionDetailsStatus()).isEqualTo(Decision.DetailStatus.UNVERIFIED);
        assertThatThrownBy(() -> service.confirm(order.taskId(), user, 1, STANDARD))
                .isInstanceOf(ResponseStatusException.class);
    }
}
