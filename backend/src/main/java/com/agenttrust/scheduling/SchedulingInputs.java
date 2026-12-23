package com.agenttrust.scheduling;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.trace.TraceReport.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import java.util.*;

/** Reconcile the scheduler's declared calendar inputs against all witnessed lookups. */
final class SchedulingInputs {
    private SchedulingInputs() {}

    static Set<UUID> checkInputs(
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

    static Map<String, String> collectAvailability(
            EvidenceGraph graph,
            Evidence auth,
            Evidence decision,
            List<String> required,
            Set<UUID> referenced,
            List<String> missing,
            List<Finding> findings) {
        var scope = auth.output();
        var busy = new TreeMap<String, String>();
        // Scan the full authorized prefix so a fetched but omitted calendar still constrains the slot.
        for (var lookup : graph.timeline) {
            if (lookup.eventType() != INGEST
                    || !"LOOKUP".equals(lookup.action())
                    || !auth.authorizationId().equals(lookup.authorizationId())) continue;
            var person = lookup.output().getOrDefault("attendee", "");
            var call = parent(graph, lookup);
            if (!required.contains(person)
                    || !lookup.agentId().equals("CalendarAgent-" + person)
                    || lookup.sourceType()
                            != (lookup.schemaVersion() == Evidence.EXTERNAL
                                    ? Source.AGENT_GENERATED
                                    : Source.TRUSTED_TOOL)
                    || !validStart(graph, call)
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

    private static boolean validStart(EvidenceGraph graph, Evidence call) {
        if (call.eventType() == ACCEPT) return true;
        if (call.eventType() != RETRY) return false;
        var failure = parent(graph, call);
        var start = parent(graph, failure);
        return start.eventType() == ACCEPT
                && "RESULT_UNKNOWN".equals(failure.output().get("error"))
                && start.id().toString().equals(call.input().get("call"))
                && Objects.equals(
                        start.input().get("requestDigest"), call.input().get("requestDigest"))
                && com.agenttrust.evidence.ToolScope.digest(call.action(), call.input())
                        .equals(call.input().get("requestDigest"));
    }

    static String ids(List<Evidence> events) {
        return String.join(
                ",", events.stream().map(e -> e.id().toString()).sorted().toList());
    }

    static void checkInput(
            Evidence call, Map<String, String> expected, String code, List<String> missing, List<Finding> findings) {
        for (var entry : new TreeMap<>(expected).entrySet()) {
            var actual = call.input().get(entry.getKey());
            if (!entry.getValue().equals(actual))
                gap(missing, findings, call, code + "_" + entry.getKey(), entry.getValue(), actual);
        }
    }

    static void gap(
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

    static Evidence parent(EvidenceGraph graph, Evidence event) {
        return graph.nodes.get(event.parentEventId());
    }
}
