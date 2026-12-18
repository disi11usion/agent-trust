package com.agenttrust.scheduling;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.trace.TraceReport.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import java.util.*;

/**
 * Scheduling integrity rules. The analogue of an omitted quote is an attendee whose calendar was
 * fetched but not given to the scheduler; the analogue of a non-lowest price is a slot later than the earliest
 * one every confirmed attendee leaves free.
 */
final class SchedulingEvidence {
    private SchedulingEvidence() {}

    static void check(EvidenceGraph graph, Evidence auth, List<String> missing, List<Finding> findings) {
        var decision = resolveDecision(graph, auth, missing, findings);
        if (decision == null) return;
        var scope = auth.output();
        var required = List.of(scope.get("attendees").split(","));
        var used = graph.sources(decision, decision.eventType() == FAILURE ? Relation.DATA : Relation.DECISION);
        var referenced = checkInputs(graph, decision, used, missing, findings);
        var busy = collectAvailability(graph, auth, decision, required, referenced, missing, findings);
        for (String person : required) if (!busy.containsKey(person)) missing.add("AVAILABILITY:" + person);
        if (used.size() != required.size()) missing.add("LOOKUP_COUNT");
        if (busy.size() == required.size()) checkSlot(decision, scope, busy.values(), missing, findings);
    }

    private static Evidence resolveDecision(
            EvidenceGraph graph, Evidence auth, List<String> missing, List<Finding> findings) {
        var request = graph.timeline.getLast();
        Evidence decision;
        if (request.eventType() == FAILURE) {
            if ("LOOKUP".equals(request.action())) {
                var call = parent(graph, request);
                var person = call.input().getOrDefault("attendee", "");
                if (!request.agentId().equals("CalendarAgent-" + person)
                        || !"calendar_freebusy".equals(call.input().get("tool"))
                        || !List.of(auth.output().get("attendees").split(",")).contains(person))
                    missing.add("CALENDAR_INPUT");
                return null;
            }
            if (!"SCHEDULE".equals(request.action())) {
                missing.add("FAILURE_ACTION");
                return null;
            }
            decision = request;
        } else {
            var booking = parent(graph, request);
            var scheduled = parent(graph, parent(graph, booking));
            if (scheduled.eventType() != RETURN
                    || !"SCHEDULE".equals(scheduled.action())
                    || !graph.sources(request, Relation.DATA).equals(List.of(scheduled))) {
                gap(
                        missing,
                        findings,
                        request,
                        "SCHEDULE_RESULT",
                        scheduled.id().toString(),
                        ids(graph.sources(request, Relation.DATA)));
                return null;
            }
            var expected = new TreeMap<>(scheduled.output());
            expected.put("sourceId", scheduled.id().toString());
            checkInput(booking, expected, "BOOKING_INPUT", missing, findings);
            if (!request.output().keySet().equals(new HashSet<>(SchedulingDomain.REQUEST_FIELDS)))
                missing.add("REQUEST_FIELDS");
            decision = parent(graph, scheduled);
            if (decision.eventType() != DECISION
                    || !graph.sources(scheduled, Relation.DATA).equals(List.of(decision))
                    || scheduled.sourceType() != Source.DERIVED
                    || !scheduled.output().equals(decision.output())) {
                gap(
                        missing,
                        findings,
                        scheduled,
                        "SCHEDULE_SOURCE",
                        decision.id().toString(),
                        ids(graph.sources(scheduled, Relation.DATA)));
            }
            if (decision.eventType() != DECISION) return null;
            if (!graph.sources(decision, Relation.DATA).isEmpty() || decision.sourceType() != Source.AGENT_GENERATED)
                missing.add("SCHEDULE_DECISION");
        }
        return decision;
    }

    private static Set<UUID> checkInputs(
            EvidenceGraph graph, Evidence decision, List<Evidence> used, List<String> missing, List<Finding> findings) {
        var accepted = parent(graph, decision);
        var declared = Arrays.stream(
                        accepted.input().getOrDefault("lookupIds", "").split(",", -1))
                .sorted()
                .toList();
        if (!declared.equals(used.stream().map(e -> e.id().toString()).sorted().toList()))
            gap(
                    missing,
                    findings,
                    accepted,
                    "SCHEDULE_INPUTS",
                    ids(used),
                    accepted.input().get("lookupIds"));
        var referenced = new HashSet<UUID>();
        for (var returned : used) {
            var ingest = parent(graph, returned);
            var data = graph.sources(returned, Relation.DATA);
            if (returned.eventType() != RETURN) {
                gap(
                        missing,
                        findings,
                        decision,
                        "INVALID_DECISION_INPUT",
                        "RETURN",
                        returned.eventType().name());
                continue;
            }
            if (!"LOOKUP".equals(returned.action())
                    || ingest.eventType() != INGEST
                    || !data.equals(List.of(ingest))
                    || !returned.output().equals(ingest.output())
                    || returned.sourceType() != Source.DERIVED
                    || !referenced.add(ingest.id())) {
                gap(
                        missing,
                        findings,
                        returned,
                        "AVAILABILITY_SOURCE",
                        returned.parentEventId().toString(),
                        ids(data));
            }
        }
        return referenced;
    }

    private static Map<String, String> collectAvailability(
            EvidenceGraph graph,
            Evidence auth,
            Evidence decision,
            List<String> required,
            Set<UUID> referenced,
            List<String> missing,
            List<Finding> findings) {
        var scope = auth.output();
        var busy = new TreeMap<String, String>();
        for (var lookup : graph.timeline) {
            if (lookup.eventType() != INGEST
                    || !"LOOKUP".equals(lookup.action())
                    || !auth.authorizationId().equals(lookup.authorizationId())) continue;
            var person = lookup.output().getOrDefault("attendee", "");
            var call = parent(graph, lookup);
            if (!required.contains(person)
                    || !lookup.agentId().equals("CalendarAgent-" + person)
                    || lookup.sourceType() != Source.TRUSTED_TOOL
                    || call.eventType() != ACCEPT
                    || busy.containsKey(person)) {
                gap(missing, findings, lookup, "INVALID_LOOKUP", scope.get("attendees"), person);
                continue;
            }
            checkInput(
                    call, Map.of("attendee", person, "tool", "calendar_freebusy"), "CALENDAR_INPUT", missing, findings);
            var value = lookup.output().get("busy");
            try {
                Slots.parse(value);
            } catch (IllegalArgumentException invalid) {
                gap(missing, findings, lookup, "INVALID_BUSY", "HH:mm-HH:mm", value);
                continue;
            }
            busy.put(person, value);
            if (!referenced.contains(lookup.id())) {
                missing.add("DECISION_INPUT:" + person);
                findings.add(new Finding(
                        "OMITTED_ATTENDEE", decision.id(), lookup.id().toString(), null, "start", "end"));
            }
        }
        return busy;
    }

    private static void checkSlot(
            Evidence decision,
            Map<String, String> scope,
            Collection<String> busy,
            List<String> missing,
            List<Finding> findings) {
        var earliest = Slots.earliest(
                scope.get("windowStart"), scope.get("windowEnd"), Integer.parseInt(scope.get("durationMinutes")), busy);
        if (decision.eventType() == FAILURE) {
            if (earliest.isPresent()
                    || !"NO_COMMON_SLOT".equals(decision.output().get("error"))) missing.add("FAILURE_REASON");
            return;
        }
        Slots.Range slot;
        try {
            slot = Slots.slot(decision.output());
        } catch (IllegalArgumentException invalid) {
            gap(
                    missing,
                    findings,
                    decision,
                    "INVALID_SLOT",
                    "HH:mm",
                    decision.output().get("start"));
            return;
        }
        if (!Slots.free(slot, busy))
            findings.add(new Finding(
                    "SLOT_CONFLICT",
                    decision.id(),
                    earliest.map(Object::toString).orElse("NO_COMMON_SLOT"),
                    slot.toString(),
                    "start",
                    "end"));
        if (earliest.isEmpty())
            findings.add(new Finding("NO_COMMON_SLOT", decision.id(), null, slot.toString(), "start", "end"));
        else if (!earliest.get().equals(slot))
            findings.add(new Finding(
                    "NOT_EARLIEST", decision.id(), earliest.get().toString(), slot.toString(), "start", "end"));
    }

    private static String ids(List<Evidence> events) {
        return String.join(
                ",", events.stream().map(e -> e.id().toString()).sorted().toList());
    }

    private static void checkInput(
            Evidence call, Map<String, String> expected, String code, List<String> missing, List<Finding> findings) {
        for (var entry : new TreeMap<>(expected).entrySet()) {
            var actual = call.input().get(entry.getKey());
            if (!entry.getValue().equals(actual))
                gap(missing, findings, call, code + "_" + entry.getKey(), entry.getValue(), actual);
        }
    }

    private static void gap(
            List<String> missing, List<Finding> findings, Evidence e, String code, String expected, String actual) {
        missing.add(code);
        findings.add(new Finding(
                code,
                e.id(),
                expected,
                actual,
                code.startsWith("BOOKING_INPUT_")
                        ? new String[] {code.substring("BOOKING_INPUT_".length())}
                        : new String[] {"start", "end"}));
    }

    private static Evidence parent(EvidenceGraph graph, Evidence event) {
        return graph.nodes.get(event.parentEventId());
    }
}
