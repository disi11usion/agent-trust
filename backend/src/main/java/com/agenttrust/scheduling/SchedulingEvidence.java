package com.agenttrust.scheduling;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.trace.ParameterLineage.copy;
import static com.agenttrust.trace.ParameterLineage.origin;
import static com.agenttrust.trace.TraceReport.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import java.time.LocalTime;
import java.util.*;

/**
 * Scheduling integrity rules and lineage. The analogue of an omitted quote is an attendee whose calendar was
 * fetched but not given to the scheduler; the analogue of a non-lowest price is a slot later than the earliest
 * one every confirmed attendee leaves free.
 */
final class SchedulingEvidence {
    private SchedulingEvidence() {}

    static void check(EvidenceGraph graph, Evidence auth, List<String> missing, List<Finding> findings) {
        var scope = auth.output();
        var request = graph.timeline.getLast();
        var decisions = graph.timeline.stream()
                .filter(e ->
                        graph.ancestors.contains(e.id()) && e.eventType() == DECISION && "SCHEDULE".equals(e.action()))
                .toList();
        var data = graph.sources(request, Relation.DATA);
        if (data.size() != 1
                || data.getFirst().eventType() != RETURN
                || !"SCHEDULE".equals(data.getFirst().action())
                || !data.getFirst()
                        .id()
                        .toString()
                        .equals(caller(graph, request).input().get("sourceId"))) missing.add("SCHEDULE_RESULT");
        if (SchedulingDomain.REQUEST_FIELDS.stream()
                .anyMatch(k -> request.output().getOrDefault(k, "").isBlank())) missing.add("REQUEST_FIELDS");
        if (decisions.size() != 1) {
            missing.add("SCHEDULE");
            return;
        }
        var decision = decisions.getFirst();
        var used = graph.sources(decision, Relation.DECISION);
        var referenced = new HashSet<UUID>();
        for (var returned : used) {
            var source = graph.sources(returned, Relation.DATA);
            if (returned.eventType() != RETURN
                    || source.size() != 1
                    || !trustedLookup(source.getFirst(), auth)
                    || !returned.agentId().equals(source.getFirst().agentId())
                    || !returned.output().equals(source.getFirst().output())) missing.add("AVAILABILITY_SOURCE");
            else referenced.add(source.getFirst().id());
        }
        var busy = new ArrayList<String>();
        for (String attendee : scope.get("attendees").split(",")) {
            var lookups = graph.timeline.stream()
                    .filter(e ->
                            trustedLookup(e, auth) && attendee.equals(e.output().get("attendee")))
                    .toList();
            if (lookups.isEmpty()) missing.add("AVAILABILITY:" + attendee);
            for (var lookup : lookups) {
                busy.add(lookup.output().get("busy"));
                if (!referenced.contains(lookup.id())) {
                    missing.add("DECISION_INPUT:" + attendee);
                    findings.add(new Finding(
                            "OMITTED_ATTENDEE", decision.id(), lookup.id().toString(), null));
                }
            }
        }
        var slot = new Slots.Range(
                LocalTime.parse(decision.output().get("start")),
                LocalTime.parse(decision.output().get("end")));
        if (!Slots.free(slot, busy)) findings.add(new Finding("SLOT_CONFLICT", decision.id(), null, slot.toString()));
        var earliest = Slots.earliest(
                scope.get("windowStart"), scope.get("windowEnd"), Integer.parseInt(scope.get("durationMinutes")), busy);
        if (earliest.isPresent() && !earliest.get().equals(slot))
            findings.add(
                    new Finding("NOT_EARLIEST", decision.id(), earliest.get().toString(), slot.toString()));
    }

    // A calendar answer the platform received from the tool for one confirmed attendee under this grant.
    private static boolean trustedLookup(Evidence e, Evidence auth) {
        return e.eventType() == INGEST
                && e.sourceType() == Source.TRUSTED_TOOL
                && "LOOKUP".equals(e.action())
                && auth.authorizationId().equals(e.authorizationId())
                && e.agentId().equals("CalendarAgent-" + e.output().get("attendee"))
                && List.of(auth.output().get("attendees").split(","))
                        .contains(e.output().get("attendee"));
    }

    private static Evidence caller(EvidenceGraph graph, Evidence request) {
        return graph.nodes.get(request.parentEventId());
    }

    static List<Lineage> lineage(EvidenceGraph graph, Evidence auth, Evidence request) {
        var result = new ArrayList<Lineage>();
        for (var e : graph.timeline) {
            if (!graph.ancestors.contains(e.id())) continue;
            if (e.eventType() == DECISION && "SCHEDULE".equals(e.action())) {
                result.add(copy(e, "attendees", auth, "attendees", e.output().get("attendees")));
                result.add(copy(
                        e,
                        "durationMinutes",
                        auth,
                        "durationMinutes",
                        e.output().get("durationMinutes")));
                // The start is derived from every availability the scheduler used: it must be free in all of them.
                var used = graph.sources(e, Relation.DECISION);
                var origins = used.stream().map(u -> origin(u, "busy")).toList();
                var slot = new Slots.Range(
                        LocalTime.parse(e.output().get("start")),
                        LocalTime.parse(e.output().get("end")));
                boolean free = !used.isEmpty()
                        && Slots.free(
                                slot,
                                used.stream().map(u -> u.output().get("busy")).toList());
                result.add(new Lineage(
                        e.id(),
                        "start",
                        e.output().get("start"),
                        origins,
                        "FREE_IN_ALL_INPUTS",
                        free ? Verification.VERIFIED : Verification.MISMATCH));
                boolean exact = slot.start()
                        .plusMinutes(Long.parseLong(auth.output().get("durationMinutes")))
                        .equals(slot.end());
                result.add(new Lineage(
                        e.id(),
                        "end",
                        e.output().get("end"),
                        List.of(origin(e, "start"), origin(auth, "durationMinutes")),
                        "START_PLUS_DURATION",
                        exact ? Verification.VERIFIED : Verification.MISMATCH));
            }
            if (e.eventType() == RETURN && "SCHEDULE".equals(e.action()) || e.eventType() == EXEC_REQ) {
                var data = graph.sources(e, Relation.DATA);
                var upstream = data.size() == 1 ? data.getFirst() : null;
                for (String field : SchedulingDomain.REQUEST_FIELDS)
                    result.add(copy(e, field, upstream, field, e.output().get(field)));
            }
        }
        return List.copyOf(result);
    }
}
