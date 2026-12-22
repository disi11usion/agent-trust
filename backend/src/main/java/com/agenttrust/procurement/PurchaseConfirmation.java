package com.agenttrust.procurement;

import static com.agenttrust.procurement.ProcurementAgents.*;
import static com.agenttrust.procurement.SearchRound.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.domain.RulesVersion;
import com.agenttrust.evidence.*;
import com.agenttrust.gateway.CriticalGateway.Outcome;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.remote.RoleCalls;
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
        ApprovalPreparation approval,
        RoleCalls roles,
        Telemetry telemetry) {

    private record Request(UUID id, String user, int version, Scenario scenario, UUID owner, boolean explicit) {}

    Outcome run(
            UUID id, String user, int version, Scenario scenario, QueryTool<Query, Quote> catalog, boolean explicit) {
        keys.requireSigner();
        var request = new Request(id, user, version, scenario, UUID.randomUUID(), explicit);
        return telemetry.observe(Telemetry.WORKFLOW, () -> execute(request, catalog));
    }

    private record Initial(Request request, Step step) {}

    Outcome approve(UUID id, String user, int version, UUID event, String hash, QueryTool<Query, Quote> catalog) {
        keys.requireSigner();
        return telemetry.observe(Telemetry.WORKFLOW, () -> {
            var init = transaction.execute(_ -> {
                var task = tasks.lock(id, user);
                var prepared = approval.prepare(task, version, event, hash);
                var request = new Request(id, user, version, prepared.scenario(), UUID.randomUUID(), true);
                if (prepared.confirmed() == null) return new Initial(request, advance(request, null, null));
                dispatches.acquire(id, request.owner(), version);
                return new Initial(request, rounds.start(prepared.confirmed(), prepared.scenario(), request.owner()));
            });
            return loop(init.request(), catalog, init.step());
        });
    }

    // No transaction spans a tool wait or the interval between two duplicate checks.
    private Outcome execute(Request request, QueryTool<Query, Quote> catalog) {
        return loop(request, catalog, transaction.execute(_ -> advance(request, null, null)));
    }

    private Outcome loop(Request request, QueryTool<Query, Quote> catalog, Step step) {
        while (true) {
            switch (step) {
                case Done done -> {
                    return done.outcome();
                }
                case Remote remote -> {
                    var answer = roles.send(remote.job());
                    step = transaction.execute(_ -> advance(request, null, answer));
                }
                case Search search -> {
                    var answers = search.work().collect(catalog);
                    step = transaction.execute(_ -> advance(request, answers, null));
                }
                case Waiting ignored -> {
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException interrupted) {
                        throw new CancellationException();
                    }
                    step = transaction.execute(_ -> advance(request, null, null));
                }
                case Revoked ignored -> throw conflict("REVOKED");
            }
        }
    }

    private Step advance(Request request, List<Answer<Query, Quote>> answers, RoleCalls.Reply reply) {
        boolean arriving = answers != null || reply != null;
        var id = request.id();
        var owner = request.owner();
        var scenario = request.scenario();
        var task = request.explicit() && !arriving
                ? tasks.tryRecoveryLock(id, request.user())
                : tasks.lock(id, request.user());
        boolean replacement = request.version() == 2;
        var entry = replacement
                ? null
                : recovery.begin(
                        task,
                        request.version(),
                        domain.id(),
                        scenario.name(),
                        request.explicit(),
                        intent -> ProcurementService.validate(scenario, PurchaseIntent.Type.valueOf(intent.type())));
        if (!replacement && entry.replay() != null) {
            require(!arriving);
            return new Done(entry.replay());
        }
        if (!replacement && entry.confirmed() != null) {
            require(!arriving);
            dispatches.acquire(id, owner, request.version());
            return rounds.start(entry.confirmed(), scenario, owner);
        }
        var events = calls.checkedEvents(task);
        if (task.status() == TaskStatus.CANCELLED) {
            require(events.getLast().eventType() == Evidence.Kind.REVOKE);
            if (reply != null) roles.discard(reply);
            if (answers != null) for (var answer : answers) discard(answer);
            // Throw only after the diagnostic update commits.
            return new Revoked();
        }
        require(task.status() == TaskStatus.AUTHORIZED);
        RulesVersion.requireCurrent(domain, events.getFirst());
        var lease = dispatches.lease(id);
        if (arriving) require(lease.live() && owner.equals(lease.owner()));
        var pending = dispatches.pending(id, events);
        checkGrant(task, events, request.version());
        if (!arriving) {
            if (lease.live()) {
                if (request.explicit()) throw conflict("IN_FLIGHT");
                return new Waiting();
            }
            dispatches.acquire(id, owner, request.version());
            if (pending.getFirst().input().containsKey("roleDigest"))
                return new Remote(roles.lookup(pending.getFirst()));
            if (rounds.remote(pending)) return rounds.lookup(pending);
        }
        var writer = new EvidenceRecorder(evidence, journal, keys, domain.evidenceProfile(), id, events);
        var next = reply != null
                ? rounds.resume(task, scenario, owner, writer, events, pending.getFirst(), reply)
                : rounds.advance(task, scenario, owner, writer, events, pending, answers);
        if (next instanceof Done done) {
            dispatches.release(id, owner);
            if (!replacement) recovery.complete(entry.claim(), done.outcome());
        }
        return next;
    }

    private void checkGrant(Task task, List<Evidence> events, int version) {
        var authorization = events.stream()
                .filter(e -> e.eventType() == Evidence.Kind.AUTHORIZE)
                .toList()
                .getLast();
        var candidate = version == 1 ? null : events.get(events.indexOf(authorization) - 3);
        var id = task.id();
        var intent = candidate == null
                ? domain.intent(task.originalRequest())
                : domain.approvedIntent(task.originalRequest(), candidate).orElseThrow();
        require(authorization.eventType() == Evidence.Kind.AUTHORIZE
                && authorization.authorizationVersion() == version
                && grants.live(id, version));
        var grant = grants.grant(id, version);
        require(grant.id().equals(authorization.authorizationId())
                && grant.intentVersion() == version
                && grants.matchesIntent(id, version, intent)
                && intent.limits().equals(grant.limits())
                && String.join(",", intent.actions()).equals(grant.actions())
                && domain.authorizationScope(task.originalRequest(), intent, grant, candidate)
                        .equals(authorization.output()));
    }

    private void discard(Answer<Query, Quote> answer) {
        var quote = answer.result();
        var context = answer.query().context();
        if (quote != null && quote.envelope() != null) {
            dispatches.discard(context, Canonical.sha256(Base64.getDecoder().decode(quote.envelope())));
            return;
        }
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
