package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.agenttrust.evidence.*;
import com.agenttrust.gateway.Verdict;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

class IncrementalVerificationTest extends TraceTestSupport {
    @Autowired
    PlatformKeys keys;

    @Autowired
    HistoryAnchors anchors;

    private EvidenceGraph load(UUID id, UUID event) {
        return new EvidenceGraph(id, event, evidence.events(id, Long.MAX_VALUE), evidence.edges(id, Long.MAX_VALUE));
    }

    @Test
    void onlyNewSignaturesAreCheckedAndFullModeAlwaysVerifies() {
        var order = run(STANDARD);
        var id = order.taskId();
        var keySpy = spy(keys);
        var fast = new EvidenceVerifier(keySpy, anchors);
        var prefix = load(id, order.eventId());
        var expected = verifier.verifyFull(prefix, procurement.id());
        assertThat(fast.verify(prefix, procurement.id())).isEqualTo(expected);
        assertThat(fast.verify(load(id, order.eventId()), procurement.id())).isEqualTo(expected);
        verify(keySpy, times(prefix.timeline.size())).verify(anyString(), anyString(), anyString());
        clearInvocations(keySpy);
        workflow.execute(order.paymentRequestId(), user);
        var extended = load(id, order.eventId());
        assertThat(fast.verify(extended, procurement.id()).trusted()).isTrue();
        verify(keySpy, times(2)).verify(anyString(), anyString(), anyString());
        clearInvocations(keySpy);
        assertThat(fast.verifyFull(extended, procurement.id())).isEqualTo(fast.verify(extended, procurement.id()));
        verify(keySpy, times(extended.timeline.size())).verify(anyString(), anyString(), anyString());
        assertThat(fast.verify(extended, "wrong-domain").trusted()).isFalse();
        assertThat(fast.verify(extended, procurement.id()).trusted()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PROOF", "KEY", "CONTENT", "HISTORY", "EDGE", "SUFFIX"})
    void warmedHistoryCannotMaskDamage(String change) {
        var order = run(STANDARD);
        var id = order.taskId();
        var event = order.paymentRequestId();
        var valid = load(id, event);
        assertThat(verifier.verify(valid, procurement.id()).trusted()).isTrue();
        String sql = switch (change) {
            case "PROOF" -> "UPDATE execution_events SET signature='bad' WHERE task_id=:id AND event_no=2";
            case "KEY" -> "UPDATE execution_events SET key_id=repeat('0',64) WHERE task_id=:id AND event_no=1";
            case "CONTENT" ->
                "UPDATE execution_events SET output_summary='{}' WHERE task_id=:id AND event_type='INGEST'";
            case "HISTORY" ->
                "UPDATE execution_events SET history_hash=repeat('0',64) WHERE task_id=:id AND event_no=3";
            case "EDGE" -> "DELETE FROM execution_event_dependencies WHERE task_id=:id AND kind='DECISION'";
            default -> "UPDATE execution_events SET signature='bad' WHERE task_id=:id AND action='PAY'";
        };
        assertThat(jdbc.sql(sql).param("id", id).update()).isPositive();
        var changed = load(id, event);
        var reference = verifier.verifyFull(changed, procurement.id());
        assertThat(reference.trusted()).isFalse();
        assertThat(verifier.verify(changed, procurement.id())).isEqualTo(reference);
        if (change.equals("SUFFIX")) {
            var review = traces.review(order.eventId(), user);
            assertThat(review.report().integrity().trusted()).isTrue();
            assertThat(review.execution().fullHistoryVerified()).isFalse();
        }
        assertThat(workflow.execute(event, user).assessment().decision()).isEqualTo(Verdict.DENY);
        assertThat(payments(id)).isZero();
    }

    @Test
    void rejectedSnapshotDoesNotPrimeAnyChecks() {
        var order = run(STANDARD);
        var valid = load(order.taskId(), order.eventId());
        var nodes = new ArrayList<>(valid.timeline);
        var last = nodes.getLast();
        nodes.set(nodes.size() - 1, last.sealed(last.eventHash(), last.historyHash(), last.keyId(), "bad"));
        var bad = new EvidenceGraph(order.taskId(), order.eventId(), nodes, valid.edges);
        var signer = spy(keys);
        var fast = new EvidenceVerifier(signer, anchors);
        assertThat(fast.verify(bad, procurement.id()).trusted()).isFalse();
        clearInvocations(signer);
        assertThat(fast.verify(valid, procurement.id()).trusted()).isTrue();
        verify(signer, times(nodes.size())).verify(anyString(), anyString(), anyString());
    }
}
