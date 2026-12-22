package com.agenttrust.scheduling;

import static com.agenttrust.evidence.Evidence.*;
import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;
import static com.agenttrust.evidence.EvidenceRecorder.Ref;

import com.agenttrust.evidence.AgentTraceContext;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.runtime.QueryTool;
import com.agenttrust.runtime.TracedInvocations;
import com.agenttrust.shared.Telemetry;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Calendar lookups per attendee, a scheduler that picks a slot, and a booking agent that proposes it. */
public final class SchedulingAgents {
    /** One attendee's free/busy query. */
    public record Lookup(AgentTraceContext context, String attendee) implements QueryTool.Input {
        public String tool() {
            return "calendar_freebusy";
        }

        public Map<String, String> arguments() {
            return Map.of("attendee", attendee);
        }
    }

    /** The calendar's answer: busy ranges as "HH:MM-HH:MM" joined by commas. */
    public record Availability(Lookup query, String busy) {}

    private final TracedInvocations calls;
    private final EvidenceRecorder writer;

    public SchedulingAgents(EvidenceRecorder writer, Telemetry telemetry, long timeoutMillis) {
        this.calls = new TracedInvocations(writer, telemetry, timeoutMillis);
        this.writer = writer;
    }

    /** Looks up every confirmed attendee in parallel; returns RETURN or FAILURE events in attendee order. */
    public List<Evidence> lookup(Evidence authorization, QueryTool<Lookup, Availability> calendar) {
        return calls.parallel(acceptLookups(authorization, null), calendar, this::record);
    }

    List<TracedInvocations.Call<Lookup>> acceptLookups(Evidence authorization, String fixture) {
        var started = new ArrayList<TracedInvocations.Call<Lookup>>();
        for (var attendee : authorization.output().get("attendees").split(",")) {
            var args = Map.of("attendee", attendee, "tool", "calendar_freebusy");
            if (fixture != null)
                args = com.agenttrust.remote.RoleCalls.arguments(args, List.of(Map.of("attendee", attendee)), fixture);
            var start = writer.acceptTool("CalendarAgent-" + attendee, "LOOKUP", authorization, args);
            started.add(new TracedInvocations.Call<>(start, new Lookup(AgentTraceContext.from(start), attendee)));
        }
        return List.copyOf(started);
    }

    public static boolean validBusy(String busy) {
        try {
            Slots.parse(busy);
            return true;
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    Evidence record(Evidence start, Lookup query, Availability result) {
        return record(start, query, result, Map.of());
    }

    Evidence record(Evidence start, Lookup query, Availability result, Map<String, String> proof) {
        if (!query.equals(result.query())) {
            var failure = new HashMap<>(Map.of("error", "INVALID_TOOL_RESULT", "expected", query.attendee()));
            if (result.query() != null
                    && result.query().attendee() != null
                    && result.query().attendee().matches("[a-z]{1,16}"))
                failure.put("actual", result.query().attendee());
            return writer.step(FAILURE, start, failure, TRUSTED_PLATFORM);
        }
        if (!validBusy(result.busy())) return calls.failure(start, "INVALID_TOOL_RESULT", TRUSTED_PLATFORM);
        var ingest = writer.step(
                INGEST, start, proof, Map.of("attendee", query.attendee(), "busy", result.busy()), TRUSTED_TOOL);
        return writer.step(RETURN, ingest, ingest.output(), DERIVED, new Ref(Relation.DATA, ingest));
    }

    /**
     * The scheduler decides on a slot from the availability it was given. {@code choose} receives the busy lists
     * it may use and returns the slot start; the decision records each used lookup as a DECISION input.
     */
    public Evidence schedule(
            Evidence authorization, List<Evidence> used, Function<List<String>, Optional<String>> choose) {
        var ids = used.stream().map(e -> e.id().toString()).collect(Collectors.joining(","));
        var start = writer.accept("SchedulerAgent", "SCHEDULE", authorization, Map.of("lookupIds", ids));
        var choice = choose.apply(used.stream().map(e -> e.output().get("busy")).toList());
        return recordSchedule(authorization, used, start, choice, Map.of());
    }

    Evidence recordSchedule(
            Evidence authorization,
            List<Evidence> used,
            Evidence start,
            Optional<String> choice,
            Map<String, String> proof) {
        var scope = authorization.output();
        int minutes = Integer.parseInt(scope.get("durationMinutes"));
        if (choice.isEmpty()) {
            var inputs = used.stream().map(e -> new Ref(Relation.DATA, e)).toArray(Ref[]::new);
            return writer.step(FAILURE, start, proof, Map.of("error", "NO_COMMON_SLOT"), TRUSTED_PLATFORM, inputs);
        }
        var slotStart = Slots.time(choice.get());
        var refs = used.stream().map(e -> new Ref(Relation.DECISION, e)).toArray(Ref[]::new);
        var decision = writer.step(
                DECISION,
                start,
                proof,
                Map.of(
                        "attendees", scope.get("attendees"),
                        "durationMinutes", scope.get("durationMinutes"),
                        "start", slotStart.toString(),
                        "end", slotStart.plusMinutes(minutes).toString()),
                AGENT_GENERATED,
                refs);
        return writer.step(RETURN, decision, decision.output(), DERIVED, new Ref(Relation.DATA, decision));
    }

    /** The booking agent turns the scheduler's result into a side-effect request for the gateway. */
    public Evidence propose(Evidence scheduled) {
        var args = new HashMap<String, String>();
        for (var field : SchedulingDomain.REQUEST_FIELDS)
            args.put(field, scheduled.output().get(field));
        args.put("sourceId", scheduled.id().toString());
        var start = writer.accept("BookingAgent", "BOOK_MEETING", scheduled, args);
        return writer.step(
                EXEC_REQ, start, Map.copyOf(scheduled.output()), AGENT_GENERATED, new Ref(Relation.DATA, scheduled));
    }
}
