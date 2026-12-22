package com.agenttrust.scheduling;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.scheduling.MeetingConfirmation.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.evidence.*;
import com.agenttrust.remote.RoleCalls;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
record MeetingRoles(RoleCalls calls, DispatchRepository dispatches) {
    List<Evidence> calendarResults(
            EvidenceRecorder writer, SchedulingAgents agents, List<Evidence> starts, List<RoleCalls.Reply> replies) {
        var results = calls.results(starts, replies);
        var completed = new ArrayList<Evidence>();
        for (int i = 0; i < starts.size(); i++) {
            var start = starts.get(i);
            var response = results.get(i);
            var query = new SchedulingAgents.Lookup(
                    AgentTraceContext.from(start), start.input().get("attendee"));
            var terminal = response.error() == null
                    ? agents.record(
                            start,
                            query,
                            new SchedulingAgents.Availability(
                                    query, response.content().get("busy")),
                            response.proof())
                    : writer.step(
                            FAILURE,
                            start,
                            response.proof(),
                            Map.of("error", response.error()),
                            Evidence.Source.TRUSTED_PLATFORM);
            dispatches.finish(start, terminal, writer);
            completed.add(terminal);
        }
        return completed;
    }

    // Replace only retried attendees, preserving previously completed siblings and grant order.
    List<Evidence> ordered(List<Evidence> events, List<Evidence> completed) {
        var byRole = new HashMap<String, Evidence>();
        for (var e : events)
            if ("LOOKUP".equals(e.action()) && (e.eventType() == RETURN || e.eventType() == FAILURE))
                byRole.put(e.agentId(), e);
        for (var e : completed) byRole.put(e.agentId(), e);
        return Arrays.stream(events.get(1).output().get("attendees").split(","))
                .map(person -> Objects.requireNonNull(byRole.get("CalendarAgent-" + person)))
                .toList();
    }

    RemoteWork schedule(Request req, EvidenceRecorder writer, Evidence grant, List<Evidence> used) {
        var ids = used.stream().map(e -> e.id().toString()).collect(Collectors.joining(","));
        var scope = grant.output();
        var values = new ArrayList<Map<String, String>>();
        values.add(Map.of(
                "windowStart",
                scope.get("windowStart"),
                "windowEnd",
                scope.get("windowEnd"),
                "durationMinutes",
                scope.get("durationMinutes")));
        for (var e : used)
            values.add(Map.of("id", e.id().toString(), "busy", e.output().get("busy")));
        var args = RoleCalls.arguments(
                Map.of("lookupIds", ids), values, req.scenario().name());
        var start = writer.accept("SchedulerAgent", "SCHEDULE", grant, args);
        return new RemoteWork(List.of(calls.issue(req.owner(), start, values)));
    }

    RemoteWork book(Request req, EvidenceRecorder writer, Evidence scheduled) {
        var args = new HashMap<>(scheduled.output());
        args.put("sourceId", scheduled.id().toString());
        var values = List.of(scheduled.output());
        var start = writer.accept(
                "BookingAgent",
                "BOOK_MEETING",
                scheduled,
                RoleCalls.arguments(args, values, req.scenario().name()));
        return new RemoteWork(List.of(calls.issue(req.owner(), start, values)));
    }

    Evidence receive(
            EvidenceRecorder writer,
            SchedulingAgents agents,
            List<Evidence> events,
            Evidence start,
            RoleCalls.Reply reply) {
        var result = calls.receive(start, reply);
        Evidence terminal;
        if (result.error() != null && !"NO_COMMON_SLOT".equals(result.error())) {
            terminal = writer.step(
                    FAILURE, start, result.proof(), Map.of("error", result.error()), Evidence.Source.TRUSTED_PLATFORM);
        } else if ("BOOK_MEETING".equals(start.action())) {
            var source = events.stream()
                    .filter(e -> e.id().toString().equals(start.input().get("sourceId")))
                    .findFirst()
                    .orElseThrow();
            require(source.eventType() == RETURN
                    && source.action().equals("SCHEDULE")
                    && source.output().equals(result.content()));
            terminal = writer.step(
                    EXEC_REQ,
                    start,
                    result.proof(),
                    result.content(),
                    Evidence.Source.AGENT_GENERATED,
                    new EvidenceRecorder.Ref(Evidence.Relation.DATA, source));
        } else {
            var ids = List.of(start.input().get("lookupIds").split(","));
            var used = events.stream()
                    .filter(e ->
                            e.eventType() == RETURN && "LOOKUP".equals(e.action()) && ids.contains(e.id().toString()))
                    .toList();
            require(used.size() == ids.size());
            terminal = agents.recordSchedule(
                    events.get(1),
                    used,
                    start,
                    Optional.ofNullable(result.content().get("start")),
                    result.proof());
        }
        dispatches.finish(start, terminal, writer);
        return terminal;
    }
}
