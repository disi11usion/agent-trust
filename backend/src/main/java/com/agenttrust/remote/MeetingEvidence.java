package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;
import static com.agenttrust.remote.IntakeProtocol.*;
import static com.agenttrust.remote.Registration.reference;

import com.agenttrust.evidence.*;
import com.agenttrust.evidence.Evidence.Relation;
import com.agenttrust.evidence.EvidenceRecorder.Ref;
import com.agenttrust.scheduling.SchedulingDomain;
import java.util.*;
import java.util.stream.Collectors;

/** Reconstruct the declared operands. Only the scheduler selects a slot. */
final class MeetingEvidence {
    private MeetingEvidence() {}

    static Map<String, String> scope(Map<String, String> grant) {
        return Map.of(
                "attendees",
                grant.get("attendees"),
                "durationMinutes",
                grant.get("durationMinutes"),
                "windowStart",
                grant.get("windowStart"),
                "windowEnd",
                grant.get("windowEnd"));
    }

    static Evidence registration(
            Intent intent,
            Evidence grant,
            List<Evidence> inputs,
            Map<String, String> fields,
            List<Map<String, String>> expected) {
        switch (intent.action()) {
            case "LOOKUP" -> {
                reference(inputs.isEmpty() && intent.callee().matches("CalendarAgent-[a-z]{1,16}"));
                var person = intent.callee().substring("CalendarAgent-".length());
                check(List.of(grant.output().get("attendees").split(",")).contains(person), 403, "ATTENDEE");
                expected.add(Map.of("attendee", person));
                fields.put("attendee", person);
                fields.put("tool", "calendar_freebusy");
            }
            case "SCHEDULE" -> {
                reference(!inputs.isEmpty() && inputs.size() <= 4);
                expected.add(scope(grant.output()));
                for (var input : inputs) {
                    reference(input.eventType() == RETURN && "LOOKUP".equals(input.action()));
                    expected.add(Map.of(
                            "id", input.id().toString(), "busy", input.output().get("busy")));
                }
                fields.put(
                        "lookupIds", inputs.stream().map(e -> e.id().toString()).collect(Collectors.joining(",")));
            }
            case "BOOK_MEETING", "EXEC_BOOK" -> {
                reference(inputs.size() == 1);
                var source = inputs.getFirst();
                if ("EXEC_BOOK".equals(intent.action())) {
                    reference(source.eventType() == EXEC_REQ && "BOOK_MEETING".equals(source.action()));
                    fields.put("requestId", source.id().toString());
                    fields.put("requestHash", source.requestHash());
                } else {
                    reference(source.eventType() == RETURN && "SCHEDULE".equals(source.action()));
                    fields.putAll(source.output());
                    fields.put("sourceId", source.id().toString());
                }
                expected.add(source.output());
                return source;
            }
            default -> throw new Reject(403, "IDENTITY");
        }
        return grant;
    }

    static Evidence result(IntakeWriter writer, Evidence start, Map<String, String> content, List<Evidence> used) {
        if ("LOOKUP".equals(start.action())) {
            valid(content.keySet().equals(Set.of("attendee", "busy"))
                    && content.get("attendee").equals(start.input().get("attendee"))
                    && SchedulingDomain.validBusy(content.get("busy")));
            var ingest = writer.step(INGEST, start, Map.of(), content, AGENT_GENERATED);
            return writer.step(RETURN, ingest, Map.of(), content, DERIVED, new Ref(Relation.DATA, ingest));
        }
        valid(content.keySet().equals(Set.copyOf(SchedulingDomain.REQUEST_FIELDS)));
        if ("SCHEDULE".equals(start.action())) {
            var refs = used.stream().map(e -> new Ref(Relation.DECISION, e)).toArray(Ref[]::new);
            var decision = writer.step(DECISION, start, Map.of(), content, AGENT_GENERATED, refs);
            return writer.step(RETURN, decision, Map.of(), content, DERIVED, new Ref(Relation.DATA, decision));
        }
        valid("BOOK_MEETING".equals(start.action()) && used.size() == 1);
        return writer.step(
                EXEC_REQ, start, Map.of(), content, AGENT_GENERATED, new Ref(Relation.DATA, used.getFirst()));
    }
}
