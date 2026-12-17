package com.agenttrust.procurement;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.authorization.Intent;
import com.agenttrust.authorization.Proposal;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.evidence.EvidenceProfile;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.EvidenceVerifier;
import com.agenttrust.evidence.PlatformKeys;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.procurement.demo.ScenarioRuntime;
import com.agenttrust.shared.Telemetry;
import com.agenttrust.task.Task;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.task.TaskStatus;
import com.agenttrust.trace.TraceService;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProcurementService {
    private final TaskRepository tasks;
    private final AuthorizationRepository authorizations;
    private final EvidenceRepository evidence;
    private final EvidenceProfile profile;
    private final PlatformKeys keys;
    private final EvidenceVerifier verifier;
    private final CriticalGateway gateway;
    private final TraceService traces;
    private final Telemetry telemetry;

    public ProcurementService(
            TaskRepository tasks,
            AuthorizationRepository authorizations,
            EvidenceRepository evidence,
            EvidenceProfile profile,
            PlatformKeys keys,
            EvidenceVerifier verifier,
            CriticalGateway gateway,
            TraceService traces,
            Telemetry telemetry) {
        this.telemetry = telemetry;
        this.tasks = tasks;
        this.authorizations = authorizations;
        this.evidence = evidence;
        this.keys = keys;
        this.profile = profile;
        this.verifier = verifier;
        this.gateway = gateway;
        this.traces = traces;
    }

    @Transactional
    public Proposal submit(String user, String request) {
        keys.requireSigner();
        Intent intent = Intent.parse(request);
        var task = tasks.create(user, request);
        authorizations.appendIntent(task.id(), 1, intent);
        new EvidenceRecorder(evidence, keys, profile, task.id(), List.of()).root(user, request);
        return Proposal.of(task, intent);
    }

    @Transactional
    public CriticalGateway.Outcome confirm(UUID id, String user, int version, Scenario inputs) {
        keys.requireSigner();
        return telemetry.observe(Telemetry.WORKFLOW, () -> runConfirmation(id, user, version, inputs));
    }

    private CriticalGateway.Outcome runConfirmation(UUID id, String user, int version, Scenario inputs) {
        Task task = tasks.lock(id, user);
        require(task.status() == TaskStatus.PENDING_CONFIRMATION && version == 1);
        List<Evidence> initial = evidence.events(id, Long.MAX_VALUE);
        require(initial.size() == 1);
        var root = initial.getFirst();
        require(verifier.verify(new EvidenceGraph(id, root.id(), initial, evidence.edges(id, Long.MAX_VALUE)))
                        .trusted()
                && task.originalRequest().equals(root.output().get("request"))
                && user.equals(root.output().get("user")));
        Intent intent = Intent.parse(task.originalRequest());
        require(tasks.fresh(root.occurredAt()) && authorizations.matchesIntent(id, version, intent));
        boolean query = intent.type() == Intent.Type.SEARCH_PRODUCT;
        require(
                query
                        ? inputs == Scenario.STANDARD || inputs == Scenario.ATTEMPT_ORDER
                        : inputs != Scenario.ATTEMPT_ORDER);
        require(inputs != Scenario.REPRICE_ON_APPROVAL || intent.type() == Intent.Type.UNRESOLVED);
        var grant = authorizations.authorize(task, version, intent);
        var writer = new EvidenceRecorder(evidence, keys, profile, id, initial);
        var authorization = writer.authorize(grant.id(), grant.version(), grant.snapshot(intent, null));
        var runtime = new ScenarioRuntime(writer, telemetry);
        if (query && inputs == Scenario.STANDARD) {
            var result = runtime.compare(authorization, inputs);
            if (result.eventType() == FAILURE) return failed(task, result);
            tasks.transition(task, TaskStatus.COMPLETED);
            return new CriticalGateway.Outcome(id, result.id(), null, null, null, false);
        }
        var request = runtime.proposeOrder(authorization, inputs);
        return request.eventType() == FAILURE ? failed(task, request) : gateway.enter(task, request.id(), inputs);
    }

    private CriticalGateway.Outcome failed(Task task, Evidence failure) {
        tasks.transition(task, TaskStatus.FAILED);
        return new CriticalGateway.Outcome(task.id(), failure.id(), null, null, null, false);
    }

    @Transactional
    public CriticalGateway.Outcome approve(UUID id, String user, int version, UUID eventId, String requestHash) {
        keys.requireSigner();
        return telemetry.observe(Telemetry.WORKFLOW, () -> runApproval(id, user, version, eventId, requestHash));
    }

    private CriticalGateway.Outcome runApproval(UUID id, String user, int version, UUID eventId, String requestHash) {
        var task = tasks.lock(id, user);
        require(task.status() == TaskStatus.WAITING_APPROVAL && version == 2);
        var target = tasks.target(eventId, user);
        require(target.taskId().equals(id));
        var snapshot = traces.snapshot(task, eventId, target.eventNo());
        require(snapshot.trusted());
        var review = traces.review(task, snapshot);
        var report = review.report();
        require(id.equals(report.taskId())
                && review.authorizationActiveNow()
                && report.current().authorizationVersion() == version - 1
                && report.requestHash().equals(requestHash)
                && review.historicalAssessment().decision() == Verdict.REQUIRE_APPROVAL
                && review.recordedDecisionStatus().equals("VERIFIED")
                && review.execution().status() == ExecutionCheck.Phase.WAITING_APPROVAL
                && review.recordedDecision().decision() == Verdict.REQUIRE_APPROVAL);
        var events = snapshot.full().timeline;
        var verdict = events.getLast();
        require(verdict.eventType() == VERDICT
                && eventId.equals(verdict.parentEventId())
                && review.recordedDecision()
                        .id()
                        .toString()
                        .equals(verdict.output().get("decisionId")));
        var inputs = Scenario.valueOf(verdict.output().get("inputs"));
        var candidate = report.current();
        var intent = Intent.parse(task.originalRequest()).approved(candidate);
        require(authorizations.live(id, version - 1));
        require(authorizations.revoke(id, version - 1));
        var writer = new EvidenceRecorder(evidence, keys, profile, id, events);
        writer.gateway(REVOKE, verdict, Map.of("user", user, "reason", "REPLACED"));
        authorizations.appendIntent(id, version, intent);
        var replacement = authorizations.authorize(task, version, intent);
        var grant = writer.authorize(replacement.id(), replacement.version(), replacement.snapshot(intent, candidate));
        var request = new ScenarioRuntime(writer, telemetry).proposeOrder(grant, inputs);
        return request.eventType() == FAILURE ? failed(task, request) : gateway.enter(task, request.id(), inputs);
    }

    @Transactional
    public CriticalGateway.Outcome execute(UUID event, String user) {
        keys.requireSigner();
        var target = tasks.target(event, user);
        var task = tasks.lock(target.taskId(), user);
        return telemetry.observe("agenttrust.payment_request", () -> gateway.enter(task, event, null));
    }

    @Transactional
    public void revoke(UUID id, String user, int version) {
        keys.requireSigner();
        var task = tasks.lock(id, user);
        boolean waiting = task.status() == TaskStatus.WAITING_APPROVAL;
        require(waiting || task.status() == TaskStatus.RUNNING);
        var events = evidence.events(id, Long.MAX_VALUE);
        var tail = events.getLast();
        require(verifier.verify(new EvidenceGraph(id, tail.id(), events, evidence.edges(id, Long.MAX_VALUE)))
                .trusted());
        require(tail.eventType() == (waiting ? VERDICT : EXEC_REQ));
        require(tail.authorizationVersion() == version && authorizations.revoke(id, version));
        if (waiting) tasks.transition(task, TaskStatus.CANCELLED);
        new EvidenceRecorder(evidence, keys, profile, id, events).gateway(REVOKE, tail, Map.of("user", user));
    }
}
