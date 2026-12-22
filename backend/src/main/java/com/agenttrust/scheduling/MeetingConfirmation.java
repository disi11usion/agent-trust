package com.agenttrust.scheduling;

import static com.agenttrust.scheduling.SchedulingAgents.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.domain.RulesVersion;
import com.agenttrust.evidence.*;
import com.agenttrust.gateway.CriticalGateway.Outcome;
import com.agenttrust.remote.RoleCalls;
import com.agenttrust.runtime.QueryTool;
import com.agenttrust.runtime.TracedInvocations.Answer;
import com.agenttrust.scheduling.SchedulingService.Scenario;
import com.agenttrust.task.*;
import com.agenttrust.trace.CallHistory;
import com.agenttrust.workflow.ConfirmationRecovery;
import java.util.*;
import java.util.concurrent.CancellationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Commit admissions before leaving the pool. Rebuild and fence every continuation under the task lock. */
@Component
record MeetingConfirmation(
        TransactionTemplate transaction,
        ConfirmationRecovery recovery,
        TaskRepository tasks,
        AuthorizationRepository grants,
        SchedulingDomain domain,
        EvidenceRepository evidence,
        CallJournal journal,
        PlatformKeys keys,
        CallHistory calls,
        DispatchRepository dispatches,
        MeetingRound rounds) {
    record Request(UUID id, String user, int version, Scenario scenario, UUID owner, boolean explicit) {}

    sealed interface Step {}

    record Done(Outcome outcome) implements Step {}

    record Wait() implements Step {}

    record Revoked() implements Step {}

    record CalendarWork(com.agenttrust.runtime.TracedInvocations.Batch<Lookup> batch) implements Step {}

    record RemoteWork(List<RoleCalls.Job> jobs) implements Step {}

    record Arrived(List<Answer<Lookup, Availability>> lookups, List<RoleCalls.Reply> remote) {}

    Outcome run(
            UUID id,
            String user,
            int version,
            Scenario scenario,
            QueryTool<Lookup, Availability> custom,
            boolean explicit) {
        keys.requireSigner();
        var req = new Request(id, user, version, scenario, UUID.randomUUID(), explicit);
        Step step = transaction.execute(_ -> advance(req, null));
        while (true) {
            switch (step) {
                case Done done -> {
                    return done.outcome();
                }
                case Revoked ignored -> throw new ResponseStatusException(HttpStatus.CONFLICT, "REVOKED");
                case Wait ignored -> {
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException stop) {
                        throw new CancellationException();
                    }
                    step = transaction.execute(_ -> advance(req, null));
                }
                case RemoteWork work -> {
                    var reply = rounds.collect(work);
                    step = transaction.execute(_ -> advance(req, reply));
                }
                case CalendarWork work -> {
                    var reply = rounds.collect(work, custom == null ? new MockCalendar(scenario) : custom);
                    step = transaction.execute(_ -> advance(req, reply));
                }
            }
        }
    }

    private Step advance(Request req, Arrived arrived) {
        var id = req.id();
        var task =
                req.explicit() && arrived == null ? tasks.tryRecoveryLock(id, req.user()) : tasks.lock(id, req.user());
        var entry =
                recovery.begin(task, req.version(), domain.id(), req.scenario().name(), req.explicit(), _ -> {});
        if (entry.replay() != null) {
            require(arrived == null);
            return new Done(entry.replay());
        }
        if (entry.confirmed() != null) {
            require(arrived == null);
            dispatches.acquire(id, req.owner(), 1);
            tasks.transition(task, TaskStatus.AUTHORIZED);
            return rounds.start(req, entry.confirmed());
        }
        var events = calls.checkedEvents(task);
        if (task.status() == TaskStatus.CANCELLED) {
            require(events.getLast().eventType() == Evidence.Kind.REVOKE);
            if (arrived != null) rounds.discard(arrived);
            return new Revoked();
        }
        require(task.status() == TaskStatus.AUTHORIZED);
        RulesVersion.requireCurrent(domain, events.getFirst());
        var lease = dispatches.lease(id);
        var pending = dispatches.pending(id, events);
        check(task, events.get(1));
        if (arrived == null) {
            if (lease.live()) {
                if (req.explicit()) throw new ResponseStatusException(HttpStatus.CONFLICT, "IN_FLIGHT");
                return new Wait();
            }
            dispatches.acquire(id, req.owner(), 1);
        } else require(lease.live() && lease.owner().equals(req.owner()));
        var writer = new EvidenceRecorder(evidence, journal, keys, domain.evidenceProfile(), id, events);
        var step = rounds.advance(req, task, events, pending, writer, arrived);
        if (step instanceof Done done) {
            dispatches.release(id, req.owner());
            recovery.complete(entry.claim(), done.outcome());
        }
        return step;
    }

    private void check(Task task, Evidence authorization) {
        var id = task.id();
        require(authorization.eventType() == Evidence.Kind.AUTHORIZE
                && authorization.authorizationVersion() == 1
                && grants.live(id, 1));
        var intent = domain.intent(task.originalRequest());
        var grant = grants.grant(id, 1);
        require(grant.id().equals(authorization.authorizationId())
                && grant.intentVersion() == 1
                && grants.matchesIntent(id, 1, intent)
                && intent.limits().equals(grant.limits())
                && String.join(",", intent.actions()).equals(grant.actions())
                && domain.authorizationScope(task.originalRequest(), intent, grant, null)
                        .equals(authorization.output()));
    }
}
