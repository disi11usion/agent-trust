package com.agenttrust.procurement;

import static com.agenttrust.procurement.ProcurementAgents.*;
import static com.agenttrust.procurement.SearchRound.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.domain.RulesVersion;
import com.agenttrust.evidence.*;
import com.agenttrust.gateway.CriticalGateway.Outcome;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.runtime.QueryTool;
import com.agenttrust.runtime.TracedInvocations.Answer;
import com.agenttrust.shared.Telemetry;
import com.agenttrust.task.*;
import com.agenttrust.trace.CallHistory;
import com.agenttrust.workflow.ConfirmationRecovery;
import java.util.*;
import java.util.concurrent.CancellationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Component
record PurchaseConfirmation(
        TransactionTemplate transaction,
        ConfirmationRecovery recovery,
        TaskRepository tasks,
        AuthorizationRepository grants,
        ProcurementDomain domain,
        EvidenceRepository evidence,
        CallJournal journal,
        PlatformKeys keys,
        CallHistory calls,
        DispatchRepository dispatches,
        SearchRound rounds,
        Telemetry telemetry) {

    private record Request(UUID id, String user, int version, Scenario scenario, UUID owner, boolean explicit) {}

    Outcome run(
            UUID id, String user, int version, Scenario scenario, QueryTool<Query, Quote> catalog, boolean explicit) {
        keys.requireSigner();
        var request = new Request(id, user, version, scenario, UUID.randomUUID(), explicit);
        return telemetry.observe(Telemetry.WORKFLOW, () -> execute(request, catalog));
    }

    // No transaction spans a tool wait or the interval between two duplicate checks.
    private Outcome execute(Request request, QueryTool<Query, Quote> catalog) {
        Step step = transaction.execute(_ -> advance(request, null));
        while (true) {
            switch (step) {
                case Done done -> {
                    return done.outcome();
                }
                case Search search -> {
                    var answers = search.collect(request.scenario(), catalog, telemetry);
                    step = transaction.execute(_ -> advance(request, answers));
                }
                case Waiting ignored -> {
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException interrupted) {
                        throw new CancellationException();
                    }
                    step = transaction.execute(_ -> advance(request, null));
                }
                case Revoked ignored -> throw conflict("REVOKED");
            }
        }
    }

    private Step advance(Request request, List<Answer<Query, Quote>> answers) {
        var id = request.id();
        var owner = request.owner();
        var scenario = request.scenario();
        var task = request.explicit() && answers == null
                ? tasks.tryRecoveryLock(id, request.user())
                : tasks.lock(id, request.user());
        var entry = recovery.begin(
                task,
                request.version(),
                domain.id(),
                scenario.name(),
                request.explicit(),
                intent -> ProcurementService.validate(scenario, PurchaseIntent.Type.valueOf(intent.type())));
        if (entry.replay() != null) {
            require(answers == null);
            return new Done(entry.replay());
        }
        if (entry.confirmed() != null) {
            require(answers == null);
            dispatches.acquire(id, owner);
            return rounds.start(entry.confirmed(), scenario, owner);
        }
        var events = calls.checkedEvents(task);
        if (task.status() == TaskStatus.CANCELLED) {
            require(events.getLast().eventType() == Evidence.Kind.REVOKE);
            if (answers != null) for (var answer : answers) discard(answer);
            // Throw only after the diagnostic update commits.
            return new Revoked();
        }
        require(task.status() == TaskStatus.AUTHORIZED);
        RulesVersion.requireCurrent(domain, events.getFirst());
        var lease = dispatches.lease(id);
        if (answers != null) require(lease.live() && owner.equals(lease.owner()));
        var pending = dispatches.pending(id, events);
        checkGrant(task, events.get(1));
        if (answers == null) {
            if (lease.live()) {
                if (request.explicit()) throw conflict("IN_FLIGHT");
                return new Waiting();
            }
            dispatches.acquire(id, owner);
        }
        var writer = new EvidenceRecorder(evidence, journal, keys, domain.evidenceProfile(), id, events);
        var next = rounds.advance(task, scenario, owner, writer, events, pending, answers);
        if (next instanceof Done done) {
            dispatches.release(id, owner);
            recovery.complete(entry.claim(), done.outcome());
        }
        return next;
    }

    private void checkGrant(Task task, Evidence authorization) {
        var id = task.id();
        var intent = domain.intent(task.originalRequest());
        require(authorization.eventType() == Evidence.Kind.AUTHORIZE
                && authorization.authorizationVersion() == 1
                && grants.live(id, 1));
        var grant = grants.grant(id, 1);
        require(grant.id().equals(authorization.authorizationId())
                && grant.intentVersion() == 1
                && grants.matchesIntent(id, 1, intent)
                && intent.limits().equals(grant.limits())
                && String.join(",", intent.actions()).equals(grant.actions())
                && domain.authorizationScope(task.originalRequest(), intent, grant, null)
                        .equals(authorization.output()));
    }

    private void discard(Answer<Query, Quote> answer) {
        var quote = answer.result();
        var context = answer.query().context();
        var digest = Canonical.hash(
                "discarded-search/v1",
                context.attemptId(),
                answer.error(),
                quote == null ? null : quote.price(),
                quote == null ? null : Boolean.toString(quote.outOfStock()),
                quote == null || quote.query() == null ? null : quote.query().toString());
        dispatches.discard(context, digest);
    }

    private static ResponseStatusException conflict(String code) {
        return new ResponseStatusException(HttpStatus.CONFLICT, code);
    }
}
