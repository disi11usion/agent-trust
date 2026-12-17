package com.agenttrust.trace;

import static com.agenttrust.trace.Evidence.Kind.*;
import static com.agenttrust.trace.ProcurementRepository.*;
import static com.agenttrust.trace.ProcurementService.require;

import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
class CriticalGateway {
    private final ProcurementRepository tasks;
    private final TraceService traces;
    private final EvidenceRepository evidence;
    private final PlatformKeys keys;
    private final Telemetry telemetry;

    CriticalGateway(
            ProcurementRepository tasks,
            TraceService traces,
            EvidenceRepository evidence,
            PlatformKeys keys,
            Telemetry telemetry) {
        this.telemetry = telemetry;
        this.tasks = tasks;
        this.traces = traces;
        this.evidence = evidence;
        this.keys = keys;
    }

    record Outcome(
            UUID taskId, UUID eventId, Assessment assessment, UUID paymentRequestId, UUID receipt, boolean replay) {}

    // The caller holds the task row lock. No mutable client parameters enter the command.
    @Transactional(propagation = Propagation.MANDATORY)
    Outcome enter(Task task, UUID eventId, ProcurementRuntime.Inputs inputs) {
        UUID id = task.id();
        var target = tasks.target(eventId, task.userId());
        require(target.taskId().equals(id));
        var snapshot = telemetry.observe(
                "agenttrust.trace.reconstruct", () -> traces.snapshot(task, eventId, target.eventNo()));
        var report = snapshot.report();
        var request = report.current();
        require(request != null && request.eventType() == EXEC_REQ);
        boolean order = inputs != null;
        require(request.action().equals(order ? "CREATE_ORDER" : "PAY"));
        Assessment assessment = telemetry.observe("agenttrust.gateway.evaluate", () -> traces.assess(task, report));
        var events = report.executionTimeline();
        boolean trusted = snapshot.trusted();
        if (trusted) {
            events = snapshot.full().timeline;
            if (order) require(events.getLast().id().equals(eventId));
        }
        if (!order) {
            var last = events.getLast();
            if (task.status().equals("COMPLETED")) {
                require(trusted
                        && assessment.decision().equals("ALLOW")
                        && last.eventType() == EXEC_RESULT
                        && last.action().equals("PAY"));
                var check = ExecutionCheck.verify(
                        snapshot.full(), eventId, tasks.decisions(id), tasks.orders(id), tasks.payments(id));
                require(check.status().equals("COMMITTED"));
                UUID receipt = UUID.fromString(check.resource());
                require(receipt.toString().equals(last.output().get("receipt")));
                return new Outcome(id, eventId, assessment, null, receipt, true);
            }
            require(task.status().equals("RUNNING"));
            if (last.eventType() == REVOKE) assessment = Assessment.deny("REVOKED");
            else if (!last.id().equals(eventId)) assessment = Assessment.deny("STALE_CHECKPOINT");
        }

        require(request.schemaVersion() == Evidence.SCHEMA);
        if (!trusted) {
            org.slf4j.LoggerFactory.getLogger(CriticalGateway.class)
                    .error("security_audit code=UNTRUSTED_EVIDENCE event={}", eventId);
            assessment = Assessment.deny("UNTRUSTED_EVIDENCE");
        }
        if (!assessment.decision().equals("DENY") && !tasks.live(id, request.authorizationVersion())) {
            assessment = Assessment.deny("INACTIVE_GRANT");
        }
        Command command = null;
        UUID locked = null;
        if (assessment.decision().equals("ALLOW")) {
            var values = request.output();
            command = new Command(
                    id,
                    eventId,
                    request.authorizationVersion(),
                    values.get("productId"),
                    values.get("merchantId"),
                    Long.parseLong(values.get("amountMinor")),
                    values.get("currency"),
                    Integer.parseInt(values.get("quantity")),
                    report.requestHash());
            if (!order) {
                locked = UUID.fromString(values.get("orderId"));
                if (!tasks.matchesOrder(command, locked)) assessment = Assessment.deny("LOCK_MISMATCH");
                else {
                    var check = ExecutionCheck.verify(
                            snapshot.full(), eventId, tasks.decisions(id), tasks.orders(id), tasks.payments(id));
                    if (!"PROPOSED".equals(check.status())) assessment = Assessment.deny("UNVERIFIED_ORDER");
                }
            }
        }
        UUID decision = tasks.decide(request, assessment);
        EvidenceRecorder writer = trusted ? new EvidenceRecorder(evidence, keys, id, events) : null;
        var proof = new HashMap<>(Map.of(
                "decision",
                assessment.decision(),
                "reason",
                assessment.reasonCode(),
                "decisionId",
                decision.toString(),
                "requestHash",
                report.requestHash()));
        boolean waiting = assessment.decision().equals("REQUIRE_APPROVAL");
        if (waiting) proof.put("inputs", inputs.name());
        Evidence verdict = trusted ? writer.gateway(VERDICT, request, proof) : null;
        if (!assessment.decision().equals("ALLOW")) {
            tasks.transition(task, waiting ? "WAITING_APPROVAL" : "DENIED");
            return new Outcome(id, eventId, assessment, null, null, false);
        }
        if (order) {
            var values = new HashMap<>(request.output());
            values.put("orderId", tasks.order(command).toString());
            var result = writer.gateway(EXEC_RESULT, verdict, values);
            var payment = new ProcurementRuntime(writer).proposePayment(result, inputs);
            tasks.transition(task, "RUNNING");
            return new Outcome(id, eventId, assessment, payment.id(), null, false);
        }
        UUID receipt = tasks.pay(command, locked, decision);
        writer.gateway(EXEC_RESULT, verdict, Map.of("receipt", receipt.toString()));
        tasks.transition(task, "COMPLETED");
        return new Outcome(id, eventId, assessment, null, receipt, false);
    }
}
