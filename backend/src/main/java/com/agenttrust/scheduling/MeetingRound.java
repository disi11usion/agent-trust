package com.agenttrust.scheduling;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.scheduling.MeetingConfirmation.*;
import static com.agenttrust.scheduling.SchedulingAgents.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.evidence.*;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.runtime.*;
import com.agenttrust.runtime.TracedInvocations.*;
import com.agenttrust.scheduling.SchedulingService.Scenario;
import com.agenttrust.shared.Telemetry;
import com.agenttrust.task.Task;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
record MeetingRound(
        DispatchRepository dispatches,
        MeetingRoles roles,
        TaskWorkflow workflow,
        CriticalGateway gateway,
        Telemetry telemetry) {
    private static final long TIMEOUT_MS = 2000;

    Step start(Request request, TaskWorkflow.Confirmed confirmed) {
        var writer = confirmed.writer();
        var agents = new SchedulingAgents(writer);
        return publish(
                request,
                writer,
                agents.acceptLookups(
                        confirmed.authorization(),
                        roles.calls().enabled() ? request.scenario().name() : null));
    }

    private Step publish(Request req, EvidenceRecorder writer, List<Call<Lookup>> calls) {
        if (roles.calls().enabled()) {
            for (var call : calls) {
                var q = call.query();
                writer.claimTool(call.start(), q.context(), q.tool(), q.arguments());
            }
            return new RemoteWork(roles.calls()
                    .calendars(req.owner(), calls.stream().map(Call::start).toList()));
        }
        var batch = TracedInvocations.prepare(writer, calls, TIMEOUT_MS);
        dispatches.publish(
                req.id(), req.owner(), calls.stream().map(Call::start).toList(), TIMEOUT_MS);
        return new CalendarWork(batch);
    }

    Arrived collect(CalendarWork work, QueryTool<Lookup, Availability> calendar) {
        return new Arrived(TracedInvocations.invokeBatch(work.batch(), calendar, telemetry), List.of());
    }

    Arrived collect(RemoteWork work) {
        require(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var jobs = work.jobs().stream()
                    .map(job -> java.util.concurrent.CompletableFuture.supplyAsync(
                            () -> roles.calls().send(job), pool))
                    .toList();
            return new Arrived(
                    List.of(),
                    jobs.stream()
                            .map(java.util.concurrent.CompletableFuture::join)
                            .toList());
        }
    }

    void discard(Arrived arrived) {
        arrived.remote().forEach(roles.calls()::discard);
        for (var a : arrived.lookups())
            dispatches.discard(
                    a.query().context(),
                    Canonical.hash(
                            "discarded-calendar/v1",
                            a.query().context().attemptId(),
                            a.error(),
                            a.result() == null ? null : a.result().busy()));
    }

    private Lookup lookup(Evidence e) {
        return new Lookup(AgentTraceContext.from(e), e.input().get("attendee"));
    }

    Step advance(
            Request req,
            Task task,
            List<Evidence> events,
            List<Evidence> starts,
            EvidenceRecorder writer,
            Arrived arrived) {
        var agents = new SchedulingAgents(writer);
        boolean remote = starts.getFirst().input().containsKey("roleDigest");
        require(remote == roles.calls().enabled());
        if (remote) {
            if (arrived == null)
                return new RemoteWork(starts.stream().map(roles.calls()::lookup).toList());
            if ("LOOKUP".equals(starts.getFirst().action())) {
                var results = roles.calendarResults(writer, agents, starts, arrived.remote());
                var retries = new ArrayList<Call<Lookup>>();
                for (int i = 0; i < starts.size(); i++) {
                    if (starts.get(i).eventType() == ACCEPT
                            && "RESULT_UNKNOWN".equals(results.get(i).output().get("error"))) {
                        var retry = writer.retryTool(starts.get(i), results.get(i));
                        retries.add(new Call<>(retry, lookup(retry)));
                    }
                }
                if (!retries.isEmpty()) return publish(req, writer, retries);
                return schedule(task, req, writer, events.get(1), agents, roles.ordered(events, results));
            }
            var terminal = roles.receive(
                    writer, agents, events, starts.getFirst(), arrived.remote().getFirst());
            if (terminal.eventType() == FAILURE) return new Done(workflow.failed(task, terminal));
            if (terminal.eventType() == RETURN) return roles.book(req, writer, terminal);
            require(terminal.eventType() == EXEC_REQ);
            return new Done(gateway.enter(task, terminal.id(), req.scenario().name()));
        }
        var results = new ArrayList<Evidence>();
        require(arrived == null || starts.size() == arrived.lookups().size());
        for (int i = 0; i < starts.size(); i++) {
            var start = starts.get(i);
            var q = lookup(start);
            var answer = arrived == null
                    ? new Answer<Lookup, Availability>(q, null, "RESULT_UNKNOWN")
                    : arrived.lookups().get(i);
            require(answer.query().equals(q));
            var result = answer.error() == null
                    ? agents.record(start, q, answer.result())
                    : writer.step(FAILURE, start, Map.of("error", answer.error()), Evidence.Source.TRUSTED_PLATFORM);
            dispatches.finish(start, result, writer);
            results.add(result);
        }
        if (arrived == null && starts.stream().allMatch(e -> e.eventType() == ACCEPT)) {
            var retries = new ArrayList<Call<Lookup>>();
            for (int i = 0; i < starts.size(); i++) {
                var retry = writer.retryTool(starts.get(i), results.get(i));
                retries.add(new Call<>(retry, lookup(retry)));
            }
            return publish(req, writer, retries);
        }
        return schedule(task, req, writer, events.get(1), agents, results);
    }

    private Step schedule(
            Task task,
            Request req,
            EvidenceRecorder writer,
            Evidence auth,
            SchedulingAgents agents,
            List<Evidence> lookups) {
        var inputs = req.scenario();
        var failure = lookups.stream().filter(e -> e.eventType() == FAILURE).findFirst();
        if (failure.isPresent()) return new Done(workflow.failed(task, failure.get()));
        List<Evidence> used = inputs == Scenario.OMIT_LAST_ATTENDEE ? lookups.subList(0, lookups.size() - 1) : lookups;
        if (roles.calls().enabled()) return roles.schedule(req, writer, auth, used);
        var scope = auth.output();
        int minutes = Integer.parseInt(scope.get("durationMinutes"));
        var scheduled = agents.schedule(
                auth,
                used,
                busy -> inputs == Scenario.LATE_SLOT
                        ? Optional.of(java.time.LocalTime.parse(scope.get("windowEnd"))
                                .minusMinutes(minutes)
                                .toString())
                        : Slots.earliest(scope.get("windowStart"), scope.get("windowEnd"), minutes, busy)
                                .map(slot -> slot.start().toString()));

        if (scheduled.eventType() == FAILURE) return new Done(workflow.failed(task, scheduled));
        var request = agents.propose(scheduled);
        return new Done(gateway.enter(task, request.id(), inputs.name()));
    }
}
