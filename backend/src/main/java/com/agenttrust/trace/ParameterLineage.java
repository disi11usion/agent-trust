package com.agenttrust.trace;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.trace.TraceReport.*;

import com.agenttrust.evidence.Evidence;
import java.util.*;

/** Generic lineage hops and path compaction. Domains decide which hops exist. */
public final class ParameterLineage {
    private ParameterLineage() {}

    private record Key(UUID id, String field) {}

    // Compact paths index the direct hops; a shared quote may supply multiple operands.
    public static Map<String, List<UUID>> paths(UUID target, List<Lineage> hops) {
        var index = new HashMap<Key, Lineage>();
        for (var hop : hops) index.put(new Key(hop.eventId(), hop.field()), hop);
        var paths = new TreeMap<String, List<UUID>>();
        for (var hop : hops) {
            if (!target.equals(hop.eventId())) continue;
            var seen = new LinkedHashSet<UUID>();
            var visited = new HashSet<Key>();
            var queue = new ArrayDeque<Key>();
            queue.add(new Key(target, hop.field()));
            while (!queue.isEmpty()) {
                var key = queue.remove();
                if (!visited.add(key)) continue;
                seen.add(key.id());
                var step = index.get(key);
                if (step != null)
                    for (var origin : step.sources()) queue.add(new Key(origin.eventId(), origin.field()));
            }
            paths.put(hop.field(), List.copyOf(new ArrayList<>(seen).reversed()));
        }
        return Collections.unmodifiableMap(paths);
    }

    /** One operand of a hop: the value of {@code field} on {@code source}. */
    public static Origin origin(Evidence source, String field) {
        return new Origin(source.id(), field, source.output().get(field), source.sourceType());
    }

    /** A hop that copies {@code sourceField} of {@code source} into {@code field} of {@code event}. */
    public static Lineage copy(Evidence event, String field, Evidence source, String sourceField, String value) {
        if (source == null || source.output().get(sourceField) == null) {
            return new Lineage(event.id(), field, value, List.of(), "UNKNOWN", Verification.UNVERIFIED);
        }
        Verification state = switch (source.sourceType()) {
            case EXTERNAL_UNTRUSTED, UNKNOWN -> Verification.UNVERIFIED;
            default -> source.output().get(sourceField).equals(value) ? Verification.VERIFIED : Verification.MISMATCH;
        };
        return new Lineage(
                event.id(),
                field,
                value,
                List.of(origin(source, sourceField)),
                switch (source.sourceType()) {
                    case EXTERNAL_UNTRUSTED -> "EXTERNAL_UNTRUSTED";
                    case USER_CONFIRMED -> "AUTHORIZATION_CONSTRAINT";
                    default -> event.eventType() == DECISION ? "SELECT" : "COPY";
                },
                state);
    }
}
