package com.agenttrust.trace;

import static com.agenttrust.trace.Evidence.Kind.*;
import static com.agenttrust.trace.ProcurementRepository.*;
import static com.agenttrust.trace.ProcurementRuntime.Inputs;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class ProcurementService {
    private final ProcurementRepository tasks;
    private final EvidenceRepository evidence;
    private final PlatformKeys keys;
    private final EvidenceVerifier verifier;
    private final CriticalGateway gateway;
    private final TraceService traces;
    private final Telemetry telemetry;

    ProcurementService(
            ProcurementRepository tasks,
            EvidenceRepository evidence,
            PlatformKeys keys,
            EvidenceVerifier verifier,
            CriticalGateway gateway,
            TraceService traces,
            Telemetry telemetry) {
        this.telemetry = telemetry;
        this.tasks = tasks;
        this.evidence = evidence;
        this.keys = keys;
        this.verifier = verifier;
        this.gateway = gateway;
        this.traces = traces;
    }

    record Proposal(Task task, Intent intent, int version, List<String> actions) {}

    static Proposal proposal(Task task) {
        var intent = Intent.parse(task.originalRequest());
        return new Proposal(task, intent, 1, intent.actions());
    }

    @Transactional
    Proposal submit(String user, String request) {
        keys.requireSigner();
        Intent intent = Intent.parse(request);
        var task = tasks.create(user, request, intent);
        new EvidenceRecorder(evidence, keys, task.id(), List.of()).root(user, request);
        return new Proposal(task, intent, 1, intent.actions());
    }

    @Transactional
    CriticalGateway.Outcome confirm(UUID id, String user, int version, Inputs inputs) {
        keys.requireSigner();
        return telemetry.observe(Telemetry.WORKFLOW, () -> runConfirmation(id, user, version, inputs));
    }

    private CriticalGateway.Outcome runConfirmation(UUID id, String user, int version, Inputs inputs) {
        Task task = tasks.lock(id, user);
        require(task.status().equals("PENDING_CONFIRMATION") && version == 1);
        List<Evidence> initial = evidence.events(id, Long.MAX_VALUE);
        require(initial.size() == 1);
        var root = initial.getFirst();
        require(verifier.verify(new EvidenceGraph(id, root.id(), initial, evidence.edges(id, Long.MAX_VALUE)))
                        .trusted()
                && task.originalRequest().equals(root.output().get("request"))
                && user.equals(root.output().get("user")));
        Intent intent = Intent.parse(task.originalRequest());
        require(tasks.fresh(root.occurredAt()) && tasks.matchesIntent(id, version, intent));
        boolean query = intent.type() == Intent.Type.SEARCH_PRODUCT;
        require(query ? inputs == Inputs.STANDARD || inputs == Inputs.ATTEMPT_ORDER : inputs != Inputs.ATTEMPT_ORDER);
        require(inputs != Inputs.REPRICE_ON_APPROVAL || intent.type() == Intent.Type.UNRESOLVED);
        var grant = tasks.authorize(task, version, intent);
        var writer = new EvidenceRecorder(evidence, keys, id, initial);
        var authorization = writer.authorize(grant, intent, null);
        var runtime = new ProcurementRuntime(writer, telemetry);
        if (query && inputs == Inputs.STANDARD) {
            var result = runtime.compare(authorization, inputs);
            if (result.eventType() == FAILURE) return failed(task, result);
            tasks.transition(task, "COMPLETED");
            return new CriticalGateway.Outcome(id, result.id(), null, null, null, false);
        }
        var request = runtime.proposeOrder(authorization, inputs);
        return request.eventType() == FAILURE ? failed(task, request) : gateway.enter(task, request.id(), inputs);
    }

    private CriticalGateway.Outcome failed(Task task, Evidence failure) {
        tasks.transition(task, "FAILED");
        return new CriticalGateway.Outcome(task.id(), failure.id(), null, null, null, false);
    }

    @Transactional
    CriticalGateway.Outcome approve(UUID id, String user, int version, UUID eventId, String requestHash) {
        keys.requireSigner();
        return telemetry.observe(Telemetry.WORKFLOW, () -> runApproval(id, user, version, eventId, requestHash));
    }

    private CriticalGateway.Outcome runApproval(UUID id, String user, int version, UUID eventId, String requestHash) {
        var task = tasks.lock(id, user);
        require(task.status().equals("WAITING_APPROVAL") && version == 2);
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
                && review.historicalAssessment().decision().equals("REQUIRE_APPROVAL")
                && review.recordedDecisionStatus().equals("VERIFIED")
                && review.execution().status().equals("WAITING_APPROVAL")
                && review.recordedDecision().decision().equals("REQUIRE_APPROVAL"));
        var events = snapshot.full().timeline;
        var verdict = events.getLast();
        require(verdict.eventType() == VERDICT
                && eventId.equals(verdict.parentEventId())
                && review.recordedDecision()
                        .id()
                        .toString()
                        .equals(verdict.output().get("decisionId")));
        var inputs = Inputs.valueOf(verdict.output().get("inputs"));
        var candidate = report.current();
        var intent = Intent.parse(task.originalRequest()).approved(candidate);
        require(tasks.live(id, version - 1));
        require(tasks.revoke(id, version - 1));
        var writer = new EvidenceRecorder(evidence, keys, id, events);
        writer.gateway(REVOKE, verdict, Map.of("user", user, "reason", "REPLACED"));
        tasks.appendIntent(id, version, intent);
        var grant = writer.authorize(tasks.authorize(task, version, intent), intent, candidate);
        var request = new ProcurementRuntime(writer, telemetry).proposeOrder(grant, inputs);
        return request.eventType() == FAILURE ? failed(task, request) : gateway.enter(task, request.id(), inputs);
    }

    @Transactional
    CriticalGateway.Outcome execute(UUID event, String user) {
        keys.requireSigner();
        var target = tasks.target(event, user);
        var task = tasks.lock(target.taskId(), user);
        return telemetry.observe("agenttrust.payment_request", () -> gateway.enter(task, event, null));
    }

    @Transactional
    void revoke(UUID id, String user, int version) {
        keys.requireSigner();
        var task = tasks.lock(id, user);
        boolean waiting = task.status().equals("WAITING_APPROVAL");
        require(waiting || task.status().equals("RUNNING"));
        var events = evidence.events(id, Long.MAX_VALUE);
        var tail = events.getLast();
        require(verifier.verify(new EvidenceGraph(id, tail.id(), events, evidence.edges(id, Long.MAX_VALUE)))
                .trusted());
        require(tail.eventType() == (waiting ? VERDICT : EXEC_REQ));
        require(tail.authorizationVersion() == version && tasks.revoke(id, version));
        if (waiting) tasks.transition(task, "CANCELLED");
        new EvidenceRecorder(evidence, keys, id, events).gateway(REVOKE, tail, Map.of("user", user));
    }

    static void require(boolean condition) {
        if (!condition) throw new ResponseStatusException(HttpStatus.CONFLICT, "Invalid task or request state");
    }
}
