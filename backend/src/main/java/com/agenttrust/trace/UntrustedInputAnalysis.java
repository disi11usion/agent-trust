package com.agenttrust.trace;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.trace.RiskSignal.Code.*;
import static com.agenttrust.trace.RiskSignal.Level.*;

import com.agenttrust.evidence.*;
import java.util.*;

/** Work backwards once. A signed delivery links a sibling to the decision, not to every later event. */
final class UntrustedInputAnalysis {
    private UntrustedInputAnalysis() {}

    private record Link(UUID source, UUID consumer) {}

    static List<RiskSignal> resolve(EvidenceGraph graph, Evidence target, List<TraceReport.Lineage> lineage) {
        if (graph.timeline.stream().noneMatch(UntrustedInputAnalysis::external)) return List.of();
        var fields = new HashMap<Link, SortedSet<String>>();
        for (var hop : lineage) {
            for (var origin : hop.sources()) {
                if (origin.sourceType() == Evidence.Source.EXTERNAL_UNTRUSTED
                        && hop.verification() == TraceReport.Verification.UNVERIFIED
                        && Objects.equals(hop.value(), origin.value()))
                    fields.computeIfAbsent(new Link(origin.eventId(), hop.eventId()), _ -> new TreeSet<>())
                            .add(hop.field());
            }
        }
        // Reverse topological order. Choose the earliest direct consumer on a path to this target.
        var next = new HashMap<UUID, UUID>();
        next.put(target.id(), null);
        var signals = new LinkedHashMap<Link, RiskSignal>();
        for (var consumer : graph.timeline.reversed()) {
            if (!next.containsKey(consumer.id())) continue;
            for (var edge : graph.dependencies(consumer.id())) {
                if (edge.kind() != Evidence.Relation.DATA && edge.kind() != Evidence.Relation.DECISION) continue;
                var source = graph.nodes.get(edge.upstreamId());
                if (!Objects.equals(target.authorizationId(), source.authorizationId())
                        || !Objects.equals(target.authorizationVersion(), source.authorizationVersion())) continue;
                next.put(source.id(), consumer.id());
                if (!external(source)) continue;
                var key = new Link(source.id(), consumer.id());
                var affected = fields.get(key);
                signals.put(
                        key,
                        signal(
                                source,
                                consumer,
                                target,
                                next,
                                affected == null ? DEPENDENCY : VIOLATION,
                                affected == null ? List.of() : List.copyOf(affected)));
            }
            if (consumer.eventType() != DECISION && consumer.eventType() != EXEC_REQ) continue;
            var delivery = consumer.input().get("deliveredInputId");
            if (delivery == null || consumer.schemaVersion() < 2) continue;
            UUID id;
            try {
                id = UUID.fromString(delivery);
            } catch (IllegalArgumentException invalid) {
                continue;
            }
            var source = graph.nodes.get(id);
            if (source != null
                    && external(source)
                    && source.eventNo() < consumer.eventNo()
                    && source.attemptId().equals(consumer.attemptId())
                    && source.parentEventId().equals(consumer.parentEventId())
                    && source.authorizationId().equals(target.authorizationId())
                    && source.authorizationVersion().equals(target.authorizationVersion())) {
                signals.putIfAbsent(
                        new Link(id, consumer.id()), signal(source, consumer, target, next, EXPOSURE, List.of()));
            }
        }
        return signals.values().stream()
                .sorted(Comparator.comparingLong((RiskSignal r) ->
                                graph.nodes.get(r.sourceEventId()).eventNo())
                        .thenComparing(RiskSignal::decisionEventId))
                .toList();
    }

    private static boolean external(Evidence e) {
        return e.eventType() == INGEST && e.sourceType() == Evidence.Source.EXTERNAL_UNTRUSTED;
    }

    private static RiskSignal signal(
            Evidence source,
            Evidence consumer,
            Evidence target,
            Map<UUID, UUID> next,
            RiskSignal.Level level,
            List<String> fields) {
        var path = new ArrayList<UUID>();
        path.add(source.id());
        for (var id = consumer.id(); id != null; id = next.get(id)) path.add(id);
        var code = switch (level) {
            case EXPOSURE -> UNTRUSTED_INPUT_EXPOSURE;
            case DEPENDENCY -> UNTRUSTED_DECISION_DEPENDENCY;
            case VIOLATION -> UNTRUSTED_FIELD_SOURCE;
        };
        return new RiskSignal(
                code, level, source.id(), consumer.id(), target.id(), consumer.agentId(), List.copyOf(path), fields);
    }
}
