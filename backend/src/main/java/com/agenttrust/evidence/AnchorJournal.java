package com.agenttrust.evidence;

import com.agenttrust.evidence.HistoryAnchors.Pin;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Supplier;

/** The independently protected journal is authoritative. The replaceable v1 file is a projection. */
final class AnchorJournal {
    private record Version(long number, String digest, String body, Map<UUID, Pin> pins) {}

    private final Path mirror;
    private final Path directory;
    private final boolean publisher;
    private Version latest;
    private String predecessor;

    AnchorJournal(Path mirror, Path directory, boolean publisher) throws IOException {
        this.directory = directory.toRealPath();
        this.mirror = mirror.toAbsolutePath().normalize();
        this.publisher = publisher;
        if (this.mirror.getParent().toRealPath().startsWith(this.directory) || Files.isSymbolicLink(mirror))
            throw new IllegalArgumentException("Separate anchor storage required");
        current();
    }

    private Path file(long version) {
        return directory.resolve(version + ".pins");
    }

    private static String digest(String text) {
        return Canonical.sha256(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("ANCHOR_FILE_MISSING");
        return Files.readString(path);
    }

    private static void checkAdvance(Map<UUID, Pin> old, Map<UUID, Pin> next) {
        for (var pin : old.values()) {
            var replacement = next.get(pin.taskId());
            if (replacement == null
                    || replacement.eventNo() < pin.eventNo()
                    || replacement.eventNo() == pin.eventNo() && !replacement.equals(pin))
                throw new IllegalStateException("ANCHOR_DOWNGRADE");
        }
    }

    private void accept(long number, String raw) {
        String body = raw;
        if (latest != null) {
            int boundary = raw.indexOf('\n');
            if (boundary < 0) throw new IllegalStateException("ANCHOR_CHAIN_BROKEN");
            body = raw.substring(boundary + 1);
            if (!raw.equals(envelope(body))) throw new IllegalStateException("ANCHOR_CHAIN_BROKEN");
        }
        var pins = HistoryAnchors.parse(body);
        if (latest != null) {
            checkAdvance(latest.pins(), pins);
            predecessor = latest.body();
        }
        latest = new Version(number, digest(raw), body, pins);
    }

    private String envelope(String body) {
        return "v2 " + (latest.number() + 1) + " " + latest.digest() + " " + digest(body) + "\n" + body;
    }

    // Re-read the authority even on signature-cache hits. Missing or altered generations fail closed.
    synchronized Map<UUID, Pin> current() throws IOException {
        if (latest == null) accept(0, read(file(0)));
        if (!digest(read(file(latest.number()))).equals(latest.digest()))
            throw new IllegalStateException("ANCHOR_REPLACED");
        try (var files = Files.newDirectoryStream(directory, "*.pins")) {
            long count = 0;
            long highest = -1;
            for (var entry : files) {
                var name = entry.getFileName().toString();
                long index = Long.parseLong(name.substring(0, name.length() - 5));
                if (index < 0 || !file(index).equals(entry) || !Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS))
                    throw new IOException("ANCHOR_FILE_INVALID");
                highest = Math.max(index, highest);
                count++;
            }
            if (highest != count - 1) throw new IOException("ANCHOR_GENERATION_MISSING");
            if (count <= latest.number()) throw new IllegalStateException("ANCHOR_ROLLBACK");
            while (latest.number() + 1 < count) {
                long number = latest.number() + 1;
                accept(number, read(file(number)));
            }
        }
        var visible = read(mirror);
        if (!visible.equals(latest.body()) && !(publisher && visible.equals(predecessor)))
            throw new IllegalStateException("ANCHOR_MANIFEST_MISMATCH");
        return latest.pins();
    }

    /** The callback opens a fresh read-only snapshot only after acquiring the interprocess lock. */
    synchronized boolean advance(Supplier<Map<UUID, Pin>> inspect) throws IOException {
        if (!publisher) throw new IllegalStateException("Read-only anchors");
        try (var channel = FileChannel.open(
                        directory.resolve("publish.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                var lock = channel.lock()) {
            var previous = current();
            var next = inspect.get();
            if (!current().equals(previous)) throw new IllegalStateException("ANCHOR_CHANGED");
            checkAdvance(previous, next);
            // A halted publisher may have committed the journal entry but missed the mirror rename.
            if (!read(mirror).equals(latest.body())) install(mirror, latest.body(), false);
            if (previous.equals(next)) return false;
            var body = new StringBuilder();
            new TreeMap<>(next).values().forEach(pin -> body.append(pin.line()).append('\n'));
            var content = envelope(body.toString());
            long version = latest.number() + 1;
            install(file(version), content, true);
            accept(version, content);
            install(mirror, latest.body(), false);
            return true;
        }
    }

    private static void install(Path target, String value, boolean append) throws IOException {
        Path dir = target.getParent();
        var temp = Files.createTempFile(dir, ".publish-", ".tmp");
        try {
            try (var writer = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                var data = StandardCharsets.UTF_8.encode(value);
                while (data.hasRemaining()) writer.write(data);
                writer.force(true);
            }
            // Hard-link creation cannot replace a committed generation, even with a racing publisher.
            if (append) Files.createLink(target, temp);
            else Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            try (var parent = FileChannel.open(dir, StandardOpenOption.READ)) {
                parent.force(true);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
