package com.agenttrust.gateway;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.procurement.LedgerRepository.*;
import static com.agenttrust.shared.Preconditions.require;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.domain.ActionDomain;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.PlatformKeys;
import com.agenttrust.procurement.LedgerRepository;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.procurement.demo.ScenarioRuntime;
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

@Component
public class CriticalGateway {
    private static final Logger log = LoggerFactory.getLogger(CriticalGateway.class);

    private final TaskRepository tasks;
    private final AuthorizationRepository authorizations;
    private final DecisionRepository decisionStore;
    private final LedgerRepository ledger;
    private final TraceService traces;
    private final EvidenceRepository evidence;
    private final ActionDomain domain;
    private final PlatformKeys keys;
    private final Telemetry telemetry;

    public CriticalGateway(
            TaskRepository tasks,
            AuthorizationRepository authorizations,
            DecisionRepository decisionStore,
            LedgerRepository ledger,
            TraceService traces,
            EvidenceRepository evidence,
            ActionDomain domain,
            PlatformKeys keys,
            Telemetry telemetry) {
        this.telemetry = telemetry;
        this.tasks = tasks;
        this.authorizations = authorizations;
        this.decisionStore = decisionStore;
        this.ledger = ledger;
        this.traces = traces;
        this.evidence = evidence;
        this.keys = keys;
        this.domain = domain;
    }

    public record Outcome(
            UUID taskId, UUID eventId, Assessment assessment, UUID paymentRequestId, UUID receipt, boolean replay) {}

    // The caller holds the task row lock. No mutable client parameters enter the command.
    // A non-null scenario selects the CREATE_ORDER path; null selects PAY.
    @Transactional(propagation = Propagation.MANDATORY)
    public Outcome enter(Task task, UUID eventId, Scenario inputs) {
        boolean order = inputs != null;
        var target = tasks.target(eventId, task.userId());
        require(target.taskId().equals(task.id()));
        var snapshot = telemetry.observe(
                "agenttrust.trace.reconstruct", () -> traces.snapshot(task, eventId, target.eventNo()));
        var report = snapshot.report();
        var request = report.current();
        require(request != null && request.eventType() == EXEC_REQ);
        require(request.action().equals(order ? "CREATE_ORDER" : "PAY"));
        Assessment assessment = telemetry.observe("agenttrust.gateway.evaluate", () -> traces.assess(task, report));
        var events = snapshot.trusted() ? snapshot.full().timeline : report.executionTimeline();

        if (order) {
            if (snapshot.trusted()) require(events.getLast().id().equals(eventId));
        } else {
            var last = events.getLast();
            if (task.status() == TaskStatus.COMPLETED) return replayPayment(task, eventId, snapshot, assessment, last);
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
        Command command = null;
        if (assessment.decision() == Verdict.ALLOW) {
            command = command(task.id(), eventId, request, report.requestHash());
            if (!order) assessment = checkPaymentLock(task.id(), eventId, snapshot, command, request, assessment);
        }

        UUID decision = decisionStore.decide(request, assessment);
        var writer = snapshot.trusted()
                ? new EvidenceRecorder(evidence, keys, domain.evidenceProfile(), task.id(), events)
                : null;
        var verdict = snapshot.trusted()
                ? writer.gateway(VERDICT, request, proof(assessment, decision, report.requestHash(), inputs))
                : null;
        if (assessment.decision() != Verdict.ALLOW) {
            boolean waiting = assessment.decision() == Verdict.REQUIRE_APPROVAL;
            tasks.transition(task, waiting ? TaskStatus.WAITING_APPROVAL : TaskStatus.DENIED);
            return new Outcome(task.id(), eventId, assessment, null, null, false);
        }
        return order
                ? commitOrder(task, eventId, assessment, command, request, writer, verdict, inputs)
                : commitPayment(task, eventId, assessment, command, request, writer, verdict, decision);
    }

    private Outcome replayPayment(
            Task task, UUID eventId, TraceService.Snapshot snapshot, Assessment assessment, Evidence last) {
        require(snapshot.trusted()
                && assessment.decision() == Verdict.ALLOW
                && last.eventType() == EXEC_RESULT
                && last.action().equals("PAY"));
        var check = executionCheck(task.id(), eventId, snapshot);
        require(check.status() == ExecutionCheck.Phase.COMMITTED);
        UUID receipt = UUID.fromString(check.resource());
        require(receipt.toString().equals(last.output().get("receipt")));
        return new Outcome(task.id(), eventId, assessment, null, receipt, true);
    }

    private Assessment checkPaymentLock(
            UUID taskId,
            UUID eventId,
            TraceService.Snapshot snapshot,
            Command command,
            Evidence request,
            Assessment assessment) {
        UUID locked = UUID.fromString(request.output().get("orderId"));
        if (!ledger.matchesOrder(command, locked)) return Assessment.deny("LOCK_MISMATCH");
        if (executionCheck(taskId, eventId, snapshot).status() != ExecutionCheck.Phase.PROPOSED) {
            return Assessment.deny("UNVERIFIED_ORDER");
        }
        return assessment;
    }

    private Outcome commitOrder(
            Task task,
            UUID eventId,
            Assessment assessment,
            Command command,
            Evidence request,
            EvidenceRecorder writer,
            Evidence verdict,
            Scenario inputs) {
        var values = new HashMap<>(request.output());
        values.put("orderId", ledger.order(command).toString());
        var result = writer.gateway(EXEC_RESULT, verdict, values);
        var payment = new ScenarioRuntime(writer).proposePayment(result, inputs);
        tasks.transition(task, TaskStatus.RUNNING);
        return new Outcome(task.id(), eventId, assessment, payment.id(), null, false);
    }

    private Outcome commitPayment(
            Task task,
            UUID eventId,
            Assessment assessment,
            Command command,
            Evidence request,
            EvidenceRecorder writer,
            Evidence verdict,
            UUID decision) {
        UUID locked = UUID.fromString(request.output().get("orderId"));
        UUID receipt = ledger.pay(command, locked, decision);
        writer.gateway(EXEC_RESULT, verdict, Map.of("receipt", receipt.toString()));
        tasks.transition(task, TaskStatus.COMPLETED);
        return new Outcome(task.id(), eventId, assessment, null, receipt, false);
    }

    private ExecutionCheck executionCheck(UUID taskId, UUID eventId, TraceService.Snapshot snapshot) {
        return ExecutionCheck.verify(snapshot.full(), eventId, decisionStore.decisions(taskId), domain.ledger(taskId));
    }

    private static Command command(UUID taskId, UUID eventId, Evidence request, String requestHash) {
        var values = request.output();
        return new Command(
                taskId,
                eventId,
                request.authorizationVersion(),
                values.get("productId"),
                values.get("merchantId"),
                Long.parseLong(values.get("amountMinor")),
                values.get("currency"),
                Integer.parseInt(values.get("quantity")),
                requestHash);
    }

    private static Map<String, String> proof(
            Assessment assessment, UUID decision, String requestHash, Scenario inputs) {
        var proof = new HashMap<>(Map.of(
                "decision", assessment.decision().name(),
                "reason", assessment.reasonCode(),
                "decisionId", decision.toString(),
                "requestHash", requestHash));
        if (assessment.decision() == Verdict.REQUIRE_APPROVAL) proof.put("inputs", inputs.name());
        return proof;
    }
}
