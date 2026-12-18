package com.agenttrust.scheduling;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.trace.ParameterLineage.copy;
import static com.agenttrust.trace.ParameterLineage.origin;
import static com.agenttrust.trace.TraceReport.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import java.util.*;

/** Reconstruct field transformations from the decision's actual inputs. */
final class SchedulingLineage {
    private SchedulingLineage() {}

    static List<Lineage> recover(EvidenceGraph graph, Evidence auth) {
        var result = new ArrayList<Lineage>();
        for (var e : graph.timeline) {
            if (!graph.ancestors.contains(e.id())) continue;
            if (e.eventType() == DECISION && "SCHEDULE".equals(e.action())) {
                for (String field : List.of("attendees", "durationMinutes"))
                    result.add(copy(e, field, auth, field, e.output().get(field)));
                var used = graph.sources(e, Relation.DECISION);
                var origins = new ArrayList<Origin>();
                for (var u : used) origins.add(origin(u, "busy"));
                for (String field : List.of("windowStart", "windowEnd", "durationMinutes"))
                    origins.add(origin(auth, field));
                var start = Verification.UNVERIFIED;
                var end = Verification.UNVERIFIED;
                try {
                    var slot = Slots.slot(e.output());
                    int minutes = Integer.parseInt(auth.output().get("durationMinutes"));
                    end = java.time.Duration.between(slot.start(), slot.end())
                                    .equals(java.time.Duration.ofMinutes(minutes))
                            ? Verification.VERIFIED
                            : Verification.MISMATCH;
                    if (!used.isEmpty() && origins.stream().noneMatch(o -> o.value() == null)) {
                        var earliest = Slots.earliest(
                                auth.output().get("windowStart"),
                                auth.output().get("windowEnd"),
                                minutes,
                                used.stream().map(u -> u.output().get("busy")).toList());
                        start = earliest.map(Slots.Range::start)
                                        .filter(slot.start()::equals)
                                        .isPresent()
                                ? Verification.VERIFIED
                                : Verification.MISMATCH;
                    }
                } catch (IllegalArgumentException invalid) {
                    // Missing or malformed operands cannot establish this calculation.
                }
                result.add(new Lineage(
                        e.id(), "start", e.output().get("start"), List.copyOf(origins), "FREE_IN_ALL_INPUTS", start));
                result.add(new Lineage(
                        e.id(),
                        "end",
                        e.output().get("end"),
                        List.of(origin(e, "start"), origin(auth, "durationMinutes")),
                        "START_PLUS_DURATION",
                        end));
            }
            if (e.eventType() == RETURN || e.eventType() == EXEC_REQ) {
                var data = graph.sources(e, Relation.DATA);
                var upstream = data.size() == 1 ? data.getFirst() : null;
                var fields =
                        "LOOKUP".equals(e.action()) ? List.of("busy", "attendee") : SchedulingDomain.REQUEST_FIELDS;
                for (var field : fields) {
                    var hop = copy(e, field, upstream, field, e.output().get(field));
                    if (e.eventType() == RETURN && upstream != null && upstream != graph.nodes.get(e.parentEventId()))
                        hop = new Lineage(
                                e.id(), field, hop.value(), hop.sources(), hop.transformation(), Verification.MISMATCH);
                    result.add(hop);
                }
            }
        }
        return List.copyOf(result);
    }
}
