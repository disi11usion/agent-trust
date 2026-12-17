package com.agenttrust.trace;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.trace.TraceReport.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import java.util.*;

public final class ParameterLineage {
    public static final List<String> FIELDS =
            List.of("productId", "merchantId", "amountMinor", "currency", "quantity", "payee");

    public static List<Lineage> recover(EvidenceGraph graph, Evidence authorization, Evidence request) {
        var result = new ArrayList<Lineage>();
        if (authorization.output().containsKey("maximumBudget")) {
            result.add(copy(
                    request,
                    "maximumBudget",
                    authorization,
                    "maximumBudget",
                    authorization.output().get("maximumBudget")));
        }
        for (Evidence e : graph.timeline) {
            if (!graph.ancestors.contains(e.id())
                    || !Set.of(RETURN, DECISION, EXEC_REQ, EXEC_RESULT).contains(e.eventType())
                    || "PLAN".equals(e.action())) continue;
            List<Evidence> data = graph.sources(e, Relation.DATA);
            if (e.eventType() == EXEC_REQ && "PAY".equals(e.action())) {
                var locks =
                        data.stream().filter(d -> d.eventType() == EXEC_RESULT).toList();
                result.add(copy(
                        e,
                        "orderId",
                        locks.size() == 1 ? locks.getFirst() : null,
                        "orderId",
                        e.output().get("orderId")));
            }
            for (String field : FIELDS) {
                var applicable = data.stream()
                        .filter(d -> d.output().containsKey(field)
                                || (d.eventType() == INGEST && d.sourceType() == Source.TRUSTED_TOOL))
                        .toList();
                Evidence upstream = applicable.size() == 1 ? applicable.getFirst() : null;
                if (field.equals("payee") && applicable.size() > 1) {
                    upstream = applicable.stream()
                            .filter(d -> d.sourceType() == Source.EXTERNAL_UNTRUSTED)
                            .filter(d -> e.schemaVersion() == 1
                                    || d.id().toString().equals(e.input().get("payeeSource")))
                            .filter(d -> Objects.equals(d.parentEventId(), e.parentEventId()))
                            .findFirst()
                            .orElse(null);
                }
                String actual = e.output().get(field);
                if (upstream != null
                        && upstream.eventType() == INGEST
                        && upstream.sourceType() == Source.TRUSTED_TOOL) {
                    if (field.equals("amountMinor")) {
                        var inputs = List.of(
                                origin(upstream, "priceMinor"),
                                origin(upstream, "shippingMinor"),
                                origin(upstream, "discountMinor"));
                        boolean matches = Long.toString(total(upstream)).equals(actual);
                        result.add(new Lineage(
                                e.id(),
                                field,
                                actual,
                                inputs,
                                "PRICE_PLUS_SHIPPING_MINUS_DISCOUNT",
                                matches ? Verification.VERIFIED : Verification.MISMATCH));
                        continue;
                    }
                    if (field.equals("payee")) {
                        result.add(copy(e, field, upstream, "merchantId", actual));
                        continue;
                    }
                }
                result.add(copy(e, field, upstream, field, actual));
            }
        }
        return List.copyOf(result);
    }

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

    public static long total(Evidence quote) {
        var data = quote.output();
        return Math.subtractExact(
                Math.addExact(Long.parseLong(data.get("priceMinor")), Long.parseLong(data.get("shippingMinor"))),
                Long.parseLong(data.get("discountMinor")));
    }

    private static Origin origin(Evidence source, String field) {
        return new Origin(source.id(), field, source.output().get(field), source.sourceType());
    }

    private static Lineage copy(Evidence event, String field, Evidence source, String sourceField, String value) {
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
                source.sourceType() == Source.EXTERNAL_UNTRUSTED ? "EXTERNAL_UNTRUSTED" : "COPY",
                state);
    }
}
