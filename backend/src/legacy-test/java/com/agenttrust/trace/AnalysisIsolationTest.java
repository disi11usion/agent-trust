package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.analysis.*;
import com.agenttrust.gateway.Verdict;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;

class AnalysisIsolationTest extends TraceTestSupport {
    @Autowired
    AnalysisService analysis;

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void analysisCannotOverrideDenialOrWriteEvidence() {
        var order = run(OMIT_B);
        var event = order.eventId();
        var before = traces.review(event, user);
        assertThat(before.historicalAssessment().decision()).isEqualTo(Verdict.DENY);
        assertThatThrownBy(() -> analysis.analyze(event, "foreign")).isInstanceOf(ResponseStatusException.class);
        var saved = analysis.analyze(event, user);
        assertThat(saved.snapshot()).isEqualTo(before.report().evidenceSnapshot());
        assertThat(saved.suggestion())
                .isEqualTo(new ReviewAdvisor.Suggestion(ReviewAdvisor.Focus.INPUTS, ReviewAdvisor.Status.SUGGESTED));
        assertThat(jdbc.sql("""
            SELECT count(*) FROM review_advice WHERE task_id=:task AND event_id=:event
            AND snapshot=:snapshot AND provider='LOCAL_MOCK'
            """)
                        .param("task", order.taskId())
                        .param("event", event)
                        .param("snapshot", saved.snapshot())
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(traces.review(event, user)).isEqualTo(before);
        assertThat(ledger.orders(order.taskId())).isEmpty();
        assertThat(payments(order.taskId())).isZero();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void damagedSuffixCannotBeSubmittedForAnalysis() {
        var order = run(STANDARD);
        jdbc.sql("UPDATE execution_events SET signature='bad' WHERE id=:id")
                .param("id", order.paymentRequestId())
                .update();
        assertThatThrownBy(() -> analysis.analyze(order.eventId(), user)).isInstanceOf(ResponseStatusException.class);
        assertThat(jdbc.sql("SELECT count(*) FROM review_advice WHERE task_id=:task")
                        .param("task", order.taskId())
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    void rejectsAmbientTransactions() {
        var event = run(STANDARD).eventId();
        assertThatThrownBy(() -> analysis.analyze(event, user)).isInstanceOf(IllegalTransactionStateException.class);
    }
}
