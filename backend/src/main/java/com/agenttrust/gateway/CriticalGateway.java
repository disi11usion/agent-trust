package com.agenttrust.gateway;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.domain.ActionDomain;
import com.agenttrust.domain.DomainRegistry;
import com.agenttrust.evidence.CallJournal;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.PlatformKeys;
import com.agenttrust.shared.Telemetry;
import com.agenttrust.task.Task;
import com.agenttrust.task.TaskRepository;
import com.agenttrust.task.TaskStatus;
import com.agenttrust.trace.TraceService;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only path to a side effect. It reconstructs the request from signed evidence, rules on it, records a signed
 * verdict and, when allowed, hands the request to the task's domain {@link Executor}. The gateway knows the
 * lifecycle (inline or follow-up, replay, staleness, revocation, live grant) but not what is written.
 */
@Component
public class CriticalGateway {
    private static final Logger log = LoggerFactory.getLogger(CriticalGateway.class);

    private final TaskRepository tasks;
    private final AuthorizationRepository authorizations;
    private final DecisionRepository decisionStore;
    private final TraceService traces;
    private final EvidenceRepository evidence;
    private final DomainRegistry domains;
    private final CallJournal journal;
    private final PlatformKeys keys;
    private final Telemetry telemetry;

    public CriticalGateway(
            TaskRepository tasks,
            AuthorizationRepository authorizations,
            DecisionRepository decisionStore,
            TraceService traces,
            EvidenceRepository evidence,
            DomainRegistry domains,
            CallJournal journal,
            PlatformKeys keys,
            Telemetry telemetry) {
        this.telemetry = telemetry;
        this.tasks = tasks;
        this.authorizations = authorizations;
        this.decisionStore = decisionStore;
        this.traces = traces;
        this.evidence = evidence;
        this.journal = journal;
        this.keys = keys;
        this.domains = domains;
    }

    /**
     * @param paymentRequestId the follow-up request ID, retaining the original procurement API name
     * @param receipt the ledger resource a follow-up commit wrote
     */
    public record Outcome(
            UUID taskId, UUID eventId, Assessment assessment, UUID paymentRequestId, String receipt, boolean replay) {}

    /**
     * Rules on a request the workflow just proposed. {@code inputs} is an opaque demo key: it is signed into a
     * REQUIRE_APPROVAL verdict so the approval can resume the same simulation, and passed to {@link Executor#next}.
     * The caller holds the task row lock. No mutable client parameters enter the command.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Outcome enter(Task task, UUID eventId, String inputs) {
        return rule(task, eventId, Executor.Stage.INLINE, Objects.requireNonNull(inputs));
    }

    /** Rules on a pending follow-up request the user triggered, such as a payment. Replays a committed one. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Outcome execute(Task task, UUID eventId) {
        return rule(task, eventId, Executor.Stage.FOLLOW_UP, null);
    }

    private Outcome rule(Task task, UUID eventId, Executor.Stage stage, String inputs) {
        var domain = domains.of(task);
        var executor = domain.executor();
        var target = tasks.target(eventId, task.userId());
        require(target.taskId().equals(task.id()));
        var snapshot = telemetry.observe(
                "agenttrust.trace.reconstruct", () -> traces.snapshot(task, eventId, target.eventNo()));
        var report = snapshot.report();
        var request = report.current();
        require(request != null
                && request.eventType() == EXEC_REQ
                && domain.sideEffectActions().contains(request.action())
                && executor.stage(request.action()) == stage);
        Assessment assessment = telemetry.observe("agenttrust.gateway.evaluate", () -> traces.assess(task, report));
        var events = snapshot.trusted() ? snapshot.full().timeline : report.executionTimeline();

        if (stage == Executor.Stage.INLINE) {
            if (snapshot.trusted()) require(events.getLast().id().equals(eventId));
        } else {
            var last = events.getLast();
            if (task.status() == TaskStatus.COMPLETED)
                return replay(task, domain, eventId, snapshot, assessment, last, request);
            require(task.status() == TaskStatus.RUNNING);
            if (last.eventType() == REVOKE) assessment = Assessment.deny("REVOKED");
            else if (!last.id().equals(eventId)) assessment = Assessment.deny("STALE_CHECKPOINT");
        }

        require(request.schemaVersion() == Evidence.SCHEMA);
        if (!snapshot.trusted()) {
            log.error("security_audit code=UNTRUSTED_EVIDENCE event={}", eventId);
            assessment = Assessment.deny("UNTRUSTED_EVIDENCE");
        }
        if (assessment.decision() != Verdict.DENY && !authorizations.live(task.id(), request.authorizationVersion())) {
            assessment = Assessment.deny("INACTIVE_GRANT");
        }
        if (assessment.decision() == Verdict.ALLOW) {
            var lock = executor.precondition(request);
            if (lock.isPresent()) assessment = Assessment.deny(lock.get());
            else if (executionCheck(task, eventId, snapshot).status() != ExecutionCheck.Phase.PROPOSED) {
                // The pending request must not have been ruled on before, and its prefix must reconcile.
                assessment =
                        Assessment.deny(stage == Executor.Stage.FOLLOW_UP ? "UNVERIFIED_ORDER" : "UNVERIFIED_HISTORY");
            }
        }

        UUID decision = decisionStore.decide(request, assessment);
        var writer = snapshot.trusted()
                ? new EvidenceRecorder(evidence, journal, keys, domain.evidenceProfile(), task.id(), events)
                : null;
        var verdict = snapshot.trusted()
                ? writer.gateway(VERDICT, request, proof(assessment, decision, report.requestHash(), inputs))
                : null;
        if (assessment.decision() != Verdict.ALLOW) {
            boolean waiting = assessment.decision() == Verdict.REQUIRE_APPROVAL;
            tasks.transition(task, waiting ? TaskStatus.WAITING_APPROVAL : TaskStatus.DENIED);
            return new Outcome(task.id(), eventId, assessment, null, null, false);
        }

        // This writes the domain ledger. The outer transaction also commits the signed result and task status.
        var values = executor.commit(request, report.requestHash(), decision);
        String resource = values.get(executor.resourceField(request.action()));
        require(resource != null && !resource.isBlank());
        var result = writer.gateway(EXEC_RESULT, verdict, values);
        if (stage == Executor.Stage.FOLLOW_UP) {
            tasks.transition(task, TaskStatus.COMPLETED);
            return new Outcome(task.id(), eventId, assessment, null, resource, false);
        }
        var next = executor.next(writer, result, inputs);
        tasks.transition(task, next.isPresent() ? TaskStatus.RUNNING : TaskStatus.COMPLETED);
        return new Outcome(
                task.id(),
                eventId,
                assessment,
                next.map(Evidence::id).orElse(null),
                next.isPresent() ? null : resource,
                false);
    }

    // A committed follow-up is answered from the ledger it already wrote, never executed twice.
    private Outcome replay(
            Task task,
            ActionDomain domain,
            UUID eventId,
            TraceService.Snapshot snapshot,
            Assessment assessment,
            Evidence last,
            Evidence request) {
        require(snapshot.trusted()
                && assessment.decision() == Verdict.ALLOW
                && last.eventType() == EXEC_RESULT
                && last.action().equals(request.action()));
        var check = executionCheck(task, eventId, snapshot);
        require(check.status() == ExecutionCheck.Phase.COMMITTED);
        String field = domain.executor().resourceField(request.action());
        require(check.resource().equals(last.output().get(field)));
        return new Outcome(task.id(), eventId, assessment, null, check.resource(), true);
    }

    private ExecutionCheck executionCheck(Task task, UUID eventId, TraceService.Snapshot snapshot) {
        return domains.reconcile(task, snapshot.full(), eventId, decisionStore.decisions(task.id()));
    }

    private static Map<String, String> proof(Assessment assessment, UUID decision, String requestHash, String inputs) {
        var proof = new HashMap<>(Map.of(
                "decision", assessment.decision().name(),
                "reason", assessment.reasonCode(),
                "decisionId", decision.toString(),
                "requestHash", requestHash));
        if (assessment.decision() == Verdict.REQUIRE_APPROVAL) proof.put("inputs", inputs);
        return proof;
    }
}
