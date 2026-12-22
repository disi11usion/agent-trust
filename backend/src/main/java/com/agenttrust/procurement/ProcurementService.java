package com.agenttrust.procurement;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.authorization.Proposal;
import com.agenttrust.evidence.CallJournal;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.PlatformKeys;
import com.agenttrust.gateway.CriticalGateway;
import com.agenttrust.gateway.ExecutionCheck;
import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.procurement.demo.ScenarioRuntime;
import com.agenttrust.runtime.QueryTool;
import com.agenttrust.shared.Telemetry;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.task.TaskStatus;
import com.agenttrust.trace.TraceService;
import com.agenttrust.workflow.ConfirmationRecovery;
import com.agenttrust.workflow.DomainService;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The procurement workflow: confirm, run the simulated agents, and approve a held order into a new grant. */
@Service
public class ProcurementService implements DomainService {
    private final TaskWorkflow workflow;
    private final ConfirmationRecovery recovery;
    private final TaskRepository tasks;
    private final AuthorizationRepository authorizations;
    private final EvidenceRepository evidence;
    private final ProcurementDomain domain;
    private final CallJournal journal;
    private final PlatformKeys keys;
    private final CriticalGateway gateway;
    private final TraceService traces;
    private final Telemetry telemetry;

    public ProcurementService(
            TaskWorkflow workflow,
            ConfirmationRecovery recovery,
            TaskRepository tasks,
            AuthorizationRepository authorizations,
            EvidenceRepository evidence,
            ProcurementDomain domain,
            CallJournal journal,
            PlatformKeys keys,
            CriticalGateway gateway,
            TraceService traces,
            Telemetry telemetry) {
        this.workflow = workflow;
        this.recovery = recovery;
        this.telemetry = telemetry;
        this.tasks = tasks;
        this.authorizations = authorizations;
        this.evidence = evidence;
        this.journal = journal;
        this.keys = keys;
        this.domain = domain;
        this.gateway = gateway;
        this.traces = traces;
    }

    @Override
    public String domainId() {
        return ProcurementDomain.ID;
    }

    @Override
    @Transactional
    public CriticalGateway.Outcome confirm(UUID id, String user, int version, String inputs) {
        return confirm(id, user, version, DomainService.scenario(Scenario.class, inputs));
    }

    public Proposal submit(String user, String request) {
        return workflow.submit(user, request, ProcurementDomain.ID);
    }

    @Transactional
    public CriticalGateway.Outcome confirm(UUID id, String user, int version, Scenario inputs) {
        return confirm(id, user, version, inputs, null);
    }

    // Internal injection point for a local catalog. HTTP requests can select only a fixed scenario.
    @Transactional
    CriticalGateway.Outcome confirm(
            UUID id,
            String user,
            int version,
            Scenario inputs,
            QueryTool<ProcurementAgents.Query, ProcurementAgents.Quote> catalog) {
        keys.requireSigner();
        return telemetry.observe(
                Telemetry.WORKFLOW,
                () -> recovery.run(
                        id,
                        user,
                        version,
                        domainId(),
                        inputs.name(),
                        intent -> validate(inputs, PurchaseIntent.Type.valueOf(intent.type())),
                        confirmed -> simulate(
                                confirmed, inputs, new ScenarioRuntime(confirmed.writer(), telemetry, catalog))));
    }

    private CriticalGateway.Outcome simulate(
            TaskWorkflow.Confirmed confirmed, Scenario inputs, ScenarioRuntime runtime) {
        var task = confirmed.task();
        var type = PurchaseIntent.Type.valueOf(confirmed.intent().type());
        boolean query = type == PurchaseIntent.Type.SEARCH_PRODUCT;
        var id = task.id();
        if (query && inputs != Scenario.ATTEMPT_ORDER) {
            var result = runtime.compare(confirmed.authorization(), inputs);
            if (result.eventType() == FAILURE) return workflow.failed(task, result);
            if (inputs == Scenario.ATTEMPT_PAY) {
                try {
                    confirmed.writer().accept("PaymentAgent", "PAY", result, result.output());
                    throw new IllegalStateException("Unexpected payment acceptance");
                } catch (com.agenttrust.evidence.RejectedAttempt.Denied denied) {
                    if (!"ACTION_OUTSIDE_AUTHORIZATION".equals(denied.getMessage())) throw denied;
                }
            }
            tasks.transition(task, TaskStatus.COMPLETED);
            return new CriticalGateway.Outcome(id, result.id(), null, null, null, false);
        }
        var request = runtime.proposeOrder(confirmed.authorization(), inputs);
        return request.eventType() == FAILURE
                ? workflow.failed(task, request)
                : gateway.enter(task, request.id(), inputs.name());
    }

    private static void validate(Scenario inputs, PurchaseIntent.Type type) {
        boolean query = type == PurchaseIntent.Type.SEARCH_PRODUCT;
        require(
                query
                        ? inputs == Scenario.STANDARD
                                || inputs == Scenario.ATTEMPT_ORDER
                                || inputs == Scenario.ATTEMPT_PAY
                        : inputs != Scenario.ATTEMPT_ORDER && inputs != Scenario.ATTEMPT_PAY);
        require(inputs != Scenario.REPRICE_ON_APPROVAL || type == PurchaseIntent.Type.UNRESOLVED);
    }

    @Override
    @Transactional
    public CriticalGateway.Outcome approve(UUID id, String user, int version, UUID eventId, String requestHash) {
        keys.requireSigner();
        return telemetry.observe(Telemetry.WORKFLOW, () -> runApproval(id, user, version, eventId, requestHash));
    }

    private CriticalGateway.Outcome runApproval(UUID id, String user, int version, UUID eventId, String requestHash) {
        var task = tasks.lock(id, user);
        require(task.domainId().equals(ProcurementDomain.ID)
                && task.status() == TaskStatus.WAITING_APPROVAL
                && version == 2);
        var target = tasks.target(eventId, user);
        require(target.taskId().equals(id));
        var snapshot = traces.executionSnapshot(task, eventId, target.eventNo());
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
        var intent = domain.approvedIntent(task.originalRequest(), candidate).orElseThrow();
        require(authorizations.live(id, version - 1));
        require(authorizations.revoke(id, version - 1));
        var writer = new EvidenceRecorder(evidence, journal, keys, domain.evidenceProfile(), id, events);
        writer.gateway(REVOKE, verdict, Map.of("user", user, "reason", "REPLACED"));
        authorizations.appendIntent(id, version, intent);
        var replacement = authorizations.authorize(task, version, intent);
        var grant = writer.authorize(
                replacement.id(),
                replacement.version(),
                domain.authorizationScope(task.originalRequest(), intent, replacement, candidate));
        var request = new ScenarioRuntime(writer, telemetry).proposeOrder(grant, inputs);
        return request.eventType() == FAILURE
                ? workflow.failed(task, request)
                : gateway.enter(task, request.id(), inputs.name());
    }
}
