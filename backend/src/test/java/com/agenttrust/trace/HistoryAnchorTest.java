package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.STANDARD;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.*;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.server.ResponseStatusException;

class HistoryAnchorTest extends TraceTestSupport {
    @Autowired
    HistoryWitness witness;

    @Autowired
    PlatformKeys keys;

    @TempDir
    Path directory;

    @Test
    void legalSignedPrefixesCanStillBeStale() throws Exception {
        var order = run(STANDARD);
        var id = order.taskId();
        var before = traces.history(id, user);
        var oldTip = witness.checkpoint(id, user);
        var prefix = new EvidenceGraph(id, order.eventId(), before.events(), before.dependencies());
        assertThatThrownBy(() -> witness.checkpoint(id, "other")).isInstanceOf(ResponseStatusException.class);
        workflow.execute(order.paymentRequestId(), user);
        var tip = witness.checkpoint(id, user);
        var after = traces.history(id, user);
        var full = new EvidenceGraph(id, order.eventId(), after.events(), after.dependencies());
        assertThat(check(oldTip.line()).verify(full, procurement.id()).trusted())
                .isTrue();
        assertThat(check(tip.line()).verify(full, procurement.id()).trusted()).isTrue();
        var truncated = check(tip.line()).verify(prefix, procurement.id());
        assertThat(truncated.signatureValid()).isTrue();
        assertThat(truncated.historyValid()).isFalse();
        assertThat(truncated.unverifiedSegments()).containsExactly("ANCHOR_TRUNCATED");
        var wrong = new HistoryAnchors.Pin(id, tip.eventNo(), oldTip.historyHash());
        assertThat(check(wrong.line()).verify(full, procurement.id()).unverifiedSegments())
                .containsExactly("ANCHOR_MISMATCH");
        assertThatThrownBy(() -> check(tip.line() + "\n" + oldTip.line())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> check("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> check("v2 invalid")).isInstanceOf(IllegalArgumentException.class);
        assertThat(ledger.payments(id)).hasSize(1);
    }

    @Test
    void aHotPrefixCannotBypassANewlyPublishedMinimum() throws Exception {
        var order = run(STANDARD);
        var id = order.taskId();
        var old = traces.history(id, user);
        var graph = new EvidenceGraph(id, order.eventId(), old.events(), old.dependencies());
        var file = Files.writeString(
                directory.resolve("pins"), witness.checkpoint(id, user).line() + "\n");
        var guard = Files.createDirectory(directory.resolve("guard"));
        Files.copy(file, guard.resolve("0.pins"));
        var reader = new EvidenceVerifier(keys, new HistoryAnchors(file.toString(), guard.toString(), false));
        assertThat(reader.verify(graph, procurement.id()).trusted()).isTrue();
        workflow.execute(order.paymentRequestId(), user);
        var tip = witness.checkpoint(id, user);
        var publisher = new HistoryAnchors(file.toString(), guard.toString(), true);
        publisher.advance(() -> java.util.Map.of(id, tip));
        var result = reader.verify(graph, procurement.id());
        assertThat(result.signatureValid()).isTrue();
        assertThat(result.unverifiedSegments()).containsExactly("ANCHOR_TRUNCATED");
        assertThat(result).isEqualTo(reader.verifyFull(graph, procurement.id()));
    }

    private EvidenceVerifier check(String content) throws Exception {
        var file = Files.writeString(directory.resolve("pins"), content);
        return new EvidenceVerifier(keys, new HistoryAnchors(file.toString()));
    }
}
