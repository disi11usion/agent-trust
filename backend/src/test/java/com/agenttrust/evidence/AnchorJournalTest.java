package com.agenttrust.evidence;

import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.HistoryAnchors.Pin;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class AnchorJournalTest {
    @TempDir
    Path work;

    final UUID task = UUID.randomUUID();
    final Pin first = new Pin(task, 1, "a".repeat(64));
    final Pin second = new Pin(task, 2, "b".repeat(64));
    Path mirror, guard;
    HistoryAnchors publisher;

    @BeforeEach
    void provision() throws IOException {
        mirror = Files.writeString(work.resolve("pins"), first.line() + "\n");
        guard = Files.createDirectory(work.resolve("protected"));
        Files.copy(mirror, guard.resolve("0.pins"));
        publisher = open(true);
    }

    private HistoryAnchors open(boolean writer) throws IOException {
        return new HistoryAnchors(mirror.toString(), guard.toString(), writer);
    }

    @Test
    void idempotentPublicationAndInventoryProtection() throws Exception {
        var reader = open(false);
        assertThatThrownBy(() -> reader.advance(() -> Map.of(task, second))).isInstanceOf(IllegalStateException.class);
        assertThat(publisher.advance(() -> Map.of(task, second))).isTrue();
        assertThat(publisher.advance(() -> Map.of(task, second))).isFalse();
        assertThat(guard.resolve("2.pins")).doesNotExist();
        assertThatThrownBy(() -> publisher.advance(Map::of)).hasMessage("ANCHOR_DOWNGRADE");
        assertThatThrownBy(() -> publisher.advance(() -> Map.of(task, first))).hasMessage("ANCHOR_DOWNGRADE");
        assertThatThrownBy(() -> publisher.advance(() -> Map.of(task, new Pin(task, 2, first.historyHash()))))
                .hasMessage("ANCHOR_DOWNGRADE");
        assertThat(Files.readString(mirror)).isEqualTo(second.line() + "\n");
        var extra = new Pin(UUID.randomUUID(), 1, first.historyHash());
        publisher.advance(() -> Map.of(task, second, extra.taskId(), extra));
        assertThat(reader.tasks()).containsExactlyInAnyOrder(task, extra.taskId());
        assertThatThrownBy(() -> publisher.advance(() -> Map.of(task, second))).hasMessage("ANCHOR_DOWNGRADE");
    }

    @Test
    void interruptedPublicationRequiresFreshSuccessfulInspection() throws Exception {
        publisher.advance(() -> Map.of(task, second));
        Files.copy(guard.resolve("0.pins"), mirror, StandardCopyOption.REPLACE_EXISTING);
        assertThatThrownBy(() -> open(false)).hasMessage("ANCHOR_MANIFEST_MISMATCH");
        var restarted = open(true);
        assertThatThrownBy(() -> restarted.advance(() -> {
                    throw new IllegalStateException("Unavailable");
                }))
                .hasMessage("Unavailable");
        assertThat(Files.readString(mirror)).isEqualTo(first.line() + "\n");
        assertThatThrownBy(() -> restarted.advance(() -> Map.of(task, first))).hasMessage("ANCHOR_DOWNGRADE");
        assertThat(restarted.advance(() -> Map.of(task, second))).isFalse();
        assertThat(open(false).tasks()).containsExactly(task);
        assertThat(Files.readString(mirror)).isEqualTo(second.line() + "\n");
        assertThat(guard.resolve("2.pins")).doesNotExist();
    }

    @Test
    void corruptPublicationAndMissingGenerationsFailClosed() throws Exception {
        publisher.advance(() -> Map.of(task, second));
        var observer = open(false);
        var path = guard.resolve("1.pins");
        var raw = Files.readString(path);
        Files.writeString(path, raw.replace(second.historyHash(), first.historyHash()));
        assertThatThrownBy(observer::tasks).hasMessage("ANCHOR_REPLACED");
        assertThatThrownBy(() -> open(false)).hasMessage("ANCHOR_CHAIN_BROKEN");
        Files.move(path, guard.resolve("2.pins"));
        assertThatThrownBy(() -> open(false)).isInstanceOf(IOException.class);
        Files.delete(guard.resolve("2.pins"));
        assertThatThrownBy(() -> open(false)).hasMessage("ANCHOR_MANIFEST_MISMATCH");
        assertThatThrownBy(observer::tasks).isInstanceOf(java.io.UncheckedIOException.class);
    }

    @Test
    void unprovisionedOrModifiedMirrorCannotBecomeSeed() throws Exception {
        Files.writeString(mirror, second.line() + "\n");
        assertThatThrownBy(() -> open(true)).hasMessage("ANCHOR_MANIFEST_MISMATCH");
        Files.delete(guard.resolve("0.pins"));
        assertThatThrownBy(() -> open(true)).isInstanceOf(IOException.class);
    }
}
