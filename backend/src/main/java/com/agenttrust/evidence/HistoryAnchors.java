package com.agenttrust.evidence;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** A separately provisioned, read-only lower bound on history, never learned from the database at startup. */
@Component
public final class HistoryAnchors {
    public record Pin(UUID taskId, long eventNo, String historyHash) {
        public Pin {
            if (eventNo < 1 || eventNo > 1024 || !historyHash.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("Invalid history anchor");
        }

        public String line() {
            return "v1 " + taskId + " " + eventNo + " " + historyHash;
        }
    }

    private final Map<UUID, Pin> pins;

    private final AnchorJournal journal;

    public HistoryAnchors(String path) throws IOException {
        this(path, "", false);
    }

    @Autowired
    public HistoryAnchors(
            @Value("${agenttrust.anchors:}") String path,
            @Value("${agenttrust.anchor-guard:}") String guard,
            @Value("${agenttrust.publish-anchors:false}") boolean publisher)
            throws IOException {
        if ((publisher && guard.isEmpty()) || (!guard.isEmpty() && path.isEmpty()))
            throw new IllegalArgumentException("Anchor publication requires provisioned guard and manifest");
        journal = guard.isEmpty() ? null : new AnchorJournal(Path.of(path), Path.of(guard), publisher);
        pins = path.isEmpty() || journal != null ? Map.of() : parse(Files.readString(Path.of(path)));
    }

    static Map<UUID, Pin> parse(String text) {
        var loaded = new HashMap<UUID, Pin>();
        for (String line : text.lines().toList()) {
            var fields = line.split(" ", -1);
            if (fields.length != 4 || !"v1".equals(fields[0])) throw new IllegalArgumentException("Malformed anchor");
            var pin = new Pin(UUID.fromString(fields[1]), Long.parseLong(fields[2]), fields[3]);
            if (!pin.line().equals(line) || loaded.put(pin.taskId(), pin) != null)
                throw new IllegalArgumentException("Ambiguous anchor");
        }
        if (loaded.isEmpty()) throw new IllegalArgumentException("Empty anchor file");
        return Map.copyOf(loaded);
    }

    public boolean advance(Supplier<Map<UUID, Pin>> inspect) throws IOException {
        if (journal == null) throw new IllegalStateException("No protected journal");
        return journal.advance(inspect);
    }

    public static final class Unavailable extends UncheckedIOException {
        public Unavailable(IOException cause) {
            super("ANCHOR_UNAVAILABLE", cause);
        }
    }

    private Map<UUID, Pin> current() {
        try {
            return journal == null ? pins : journal.current();
        } catch (DirectoryIteratorException | SecurityException failure) {
            throw new Unavailable(new IOException(failure));
        } catch (IOException unavailable) {
            throw new Unavailable(unavailable);
        }
    }

    public Set<UUID> tasks() {
        return current().keySet();
    }

    public void check(UUID task, List<String> history) {
        var pin = current().get(task);
        if (pin != null
                && (history.size() < pin.eventNo()
                        || !history.get(Math.toIntExact(pin.eventNo() - 1)).equals(pin.historyHash())))
            throw new IllegalArgumentException("Invalid history anchor");
    }
}
