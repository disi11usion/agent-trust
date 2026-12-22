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
