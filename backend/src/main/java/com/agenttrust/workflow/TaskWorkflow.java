package com.agenttrust.workflow;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.authorization.Intent;
import com.agenttrust.authorization.Proposal;
import com.agenttrust.domain.DomainRegistry;
import com.agenttrust.evidence.CallJournal;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.EvidenceVerifier;
import com.agenttrust.evidence.PlatformKeys;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.shared.Telemetry;
import com.agenttrust.task.Task;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.task.TaskStatus;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Task steps every domain shares: submitting a request, confirming its first scope, executing a pending follow-up
 * request and revoking a grant. A domain's own service runs its agents between {@link #confirm} and the gateway.
 */
@Service
public class TaskWorkflow {
    @org.springframework.beans.factory.annotation.Value("${agenttrust.flow:internal}")
    private String flow;

    private final com.agenttrust.evidence.UserEvidence users;

    private final com.agenttrust.evidence.DispatchRepository dispatches;
    private final TaskRepository tasks;
    private final AuthorizationRepository authorizations;
    private final EvidenceRepository evidence;
    private final DomainRegistry domains;
    private final CallJournal journal;
    private final PlatformKeys keys;
    private final EvidenceVerifier verifier;
    private final CriticalGateway gateway;
    private final Telemetry telemetry;

    public TaskWorkflow(
            com.agenttrust.evidence.DispatchRepository dispatches,
            TaskRepository tasks,
            AuthorizationRepository authorizations,
            EvidenceRepository evidence,
            DomainRegistry domains,
            CallJournal journal,
            PlatformKeys keys,
            EvidenceVerifier verifier,
            CriticalGateway gateway,
            Telemetry telemetry,
            com.agenttrust.evidence.UserEvidence users) {
        this.users = users;
        this.dispatches = dispatches;
        this.tasks = tasks;
        this.authorizations = authorizations;
        this.evidence = evidence;
        this.domains = domains;
        this.journal = journal;
        this.keys = keys;
        this.verifier = verifier;
        this.gateway = gateway;
        this.telemetry = telemetry;
    }

    /** A confirmed first grant, ready for the domain's agents. */
    public record Confirmed(Task task, Intent intent, EvidenceRecorder writer, Evidence authorization) {}

    /** Records the request under {@code domainId}, its parsed intent and the signed root event. */
    @Transactional
    public Proposal submit(String user, String request, String domainId) {
        keys.requireSigner();
        if (!Set.of("internal", "external").contains(flow))
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "External submission unavailable");
        var domain = domains.of(domainId);
        Intent intent = domain.intent(request);
        var task = tasks.create(user, request, domain.id());
        authorizations.appendIntent(task.id(), 1, intent);
        if ("external".equals(flow) && com.agenttrust.procurement.ProcurementDomain.ID.equals(domainId))
            users.root(task);
        else
            new EvidenceRecorder(evidence, journal, keys, domain.evidenceProfile(), task.id(), List.of())
                    .root(user, request, domain.rulesVersion());
        return Proposal.of(task, intent);
    }

    /**
     * Locks a pending task, re-verifies its signed root against the stored request and intent, and records the
     * first authorization. The caller commits the first dispatch before waiting for a tool.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Confirmed confirm(UUID id, String user, int version, String domainId) {
        return confirm(id, user, version, domainId, _ -> {});
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Confirmed confirm(
            UUID id, String user, int version, String domainId, java.util.function.Consumer<Intent> beforeGrant) {
        keys.requireSigner();
        Task task = tasks.lock(id, user);
        require(task.domainId().equals(domainId) && task.status() == TaskStatus.PENDING_CONFIRMATION && version == 1);
        var domain = domains.of(task);
        List<Evidence> initial = evidence.events(id, Long.MAX_VALUE);
        require(initial.size() == 1);
        var root = initial.getFirst();
        require(verifier.verify(new EvidenceGraph(id, root.id(), initial, evidence.edges(id, Long.MAX_VALUE)), domainId)
                        .trusted()
                && task.originalRequest().equals(root.output().get("request"))
                && user.equals(root.output().get("user")));
        com.agenttrust.domain.RulesVersion.requireCurrent(domain, root);
        Intent intent = domain.intent(task.originalRequest());
        require(tasks.fresh(root.occurredAt()) && authorizations.matchesIntent(id, version, intent));
        beforeGrant.accept(intent);
        var grant = authorizations.authorize(task, version, intent);
        var writer = new EvidenceRecorder(evidence, journal, keys, domain.evidenceProfile(), id, initial);
        var authorization = writer.authorize(
                grant.id(), grant.version(), domain.authorizationScope(task.originalRequest(), intent, grant, null));
        return new Confirmed(task, intent, writer, authorization);
    }

    /** Ends a run whose agents failed before proposing a request. */
    @Transactional(propagation = Propagation.MANDATORY)
    public CriticalGateway.Outcome failed(Task task, Evidence failure) {
        tasks.transition(task, TaskStatus.FAILED);
        return new CriticalGateway.Outcome(task.id(), failure.id(), null, null, null, false);
    }

    @Transactional
    public CriticalGateway.Outcome execute(UUID event, String user) {
        keys.requireSigner();
        var target = tasks.target(event, user);
        var task = tasks.lock(target.taskId(), user);
        return telemetry.observe("agenttrust.execute_request", () -> gateway.execute(task, event));
    }

    @Transactional
    public void revoke(UUID id, String user, int version) {
        keys.requireSigner();
        var task = tasks.lock(id, user);
        var domain = domains.of(task);
        boolean waiting = task.status() == TaskStatus.WAITING_APPROVAL;
        boolean searching = task.status() == TaskStatus.AUTHORIZED;
        require(searching || waiting || task.status() == TaskStatus.RUNNING);
        var events = evidence.events(id, Long.MAX_VALUE);
        var tail = events.getLast();
        require(verifier.verify(
                        new EvidenceGraph(id, tail.id(), events, evidence.edges(id, Long.MAX_VALUE)), domain.id())
                .trusted());
        if (searching) {
            require(user.equals(events.getFirst().output().get("user"))
                    && task.originalRequest().equals(events.getFirst().output().get("request")));
            dispatches.cancel(id, events);
        } else require(tail.eventType() == (waiting ? VERDICT : EXEC_REQ));
        require(tail.authorizationVersion() == version && authorizations.revoke(id, version));
        if (waiting || searching) tasks.transition(task, TaskStatus.CANCELLED);
        new EvidenceRecorder(evidence, journal, keys, domain.evidenceProfile(), id, events)
                .gateway(REVOKE, tail, Map.of("user", user));
    }
}
