package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.remote.IntakeProtocol.*;

import com.agenttrust.evidence.*;
import java.util.*;
import org.springframework.stereotype.Component;

/** Detached proofs remain independent of platform checkpoint cache hits. */
@Component
public record IntakeProofs(IntakeProtocol protocol, IntakeStore store, SettlementProofs settlements) {
    /** A separate reader for one incremental verifier, never injected into live command handlers. */
    public IntakeProofs incrementalReader() {
        var reader = new IntakeProtocol(protocol.keys(), protocol.platform(), new VerifiedEnvelopes(4096));
        return new IntakeProofs(reader, store, new SettlementProofs(reader, settlements.store()));
    }

    record Binding(Evidence start, CallTicket ticket, String digest) {}

    Binding binding(EvidenceGraph graph, IntakeStore.Row row) {
        var start = graph.nodes.get(row.eventId());
        var registration = start.eventType() == RETRY ? start : graph.nodes.get(start.parentEventId());
        var ticket = DispatchWire.read(protocol, row, graph, start);
        valid(ticket.taskId().equals(graph.taskId)
                && ticket.attemptId().equals(row.attemptId())
                && ticket.eventId().equals(registration.id())
                && ticket.eventHash().equals(registration.eventHash())
                && ticket.callee().equals(start.agentId())
                && ticket.action().equals(start.action())
                && ticket.requestDigest().equals(start.input().get("requestDigest"))
                && ticket.authorizationId().equals(start.authorizationId())
                && ticket.authorizationVersion() == start.authorizationVersion()
                && ticket.caller().equals(ORCHESTRATOR)
                && Long.toString(ticket.expiresAt()).equals(start.input().get("expiresAt"))
                && Boolean.toString(ticket.inScope()).equals(start.input().get("inScope")));
        return new Binding(start, ticket, Canonical.sha256(row.response()));
    }

    public boolean verify(EvidenceGraph graph) {
        return issue(graph) == null;
    }

    /** Identify the failed check without returning envelopes, signatures or credentials. */
    public String issue(EvidenceGraph graph) {
        String problem = "INTAKE_ROOT";
        try {
            var root = graph.timeline.getFirst();
            boolean calendar = root.calendarRun();
            valid("external".equals(root.output().get("flow"))
                    && (calendar
                                    ? com.agenttrust.scheduling.SchedulingDomain.EXTERNAL_RULES
                                    : com.agenttrust.procurement.ProcurementDomain.EXTERNAL_RULES)
                            .equals(root.output().get("rulesVersion")));
            var grants = new HashMap<Integer, Evidence>();
            for (var e : graph.timeline) if (e.eventType() == AUTHORIZE) grants.put(e.authorizationVersion(), e);
            var runs = new HashMap<UUID, Evidence>();
            if (root.hasMandates()) {
                problem = "MANDATE_COUNT";
                var permits = store.mandates(graph.taskId);
                valid(permits.size()
                        == grants.size()
                                + graph.timeline.stream()
                                        .filter(e -> e.eventType() == PAYMENT_CONFIRM)
                                        .count());
                for (var stored : permits) {
                    problem = "MANDATE_PROOF:" + stored.eventId();
                    var authorization = graph.nodes.get(stored.eventId());
                    valid(stored.authorizationVersion() == authorization.authorizationVersion()
                            && (stored.paymentRequestId() == null
                                    ? authorization.eventType() == AUTHORIZE
                                    : authorization.eventType() == PAYMENT_CONFIRM
                                            && stored.paymentRequestId().equals(authorization.parentEventId())));
                    if (root.supportsSettlement())
                        valid(stored.mandateId().equals(Permit.id(authorization))
                                && runs.put(stored.mandateId(), authorization) == null);
                    valid(stored.eventId().equals(authorization.id())
                            && stored.mandateId()
                                    .equals(Permit.verify(protocol, authorization, stored.envelope())
                                            .mandateId()));
                }
            }
            problem = "INTAKE_MESSAGES";
            var rows = store.rows(graph.taskId);
            var calls = new HashMap<UUID, Binding>();
            var covered = new HashSet<UUID>();
            for (var row : rows)
                if (row.kind().equals("call-intent")) {
                    problem = "INTAKE_TICKET:" + row.eventId();
                    calls.put(row.attemptId(), binding(graph, row));
                }
            for (var row : rows) {
                problem = "INTAKE_MESSAGE:" + row.eventId();
                var event = graph.nodes.get(row.eventId());
                var run =
                        root.supportsSettlement() ? runs.get(row.mandateId()) : grants.get(row.authorizationVersion());
                valid(run != null && run.authorizationId().equals(event.authorizationId()));
                var signed = protocol.read(row.kind(), row.rawBody());
                valid(event.authorizationVersion() == row.authorizationVersion()
                        && signed.message().taskId().equals(graph.taskId)
                        && signed.message().attemptId().equals(row.attemptId())
                        && event.attemptId().equals(row.attemptId())
                        && signed.actor().equals(event.input().get("signer"))
                        && signed.digest().equals(event.input().get("wireDigest")));
                covered.add(event.id());
                if (event.eventType() == ACCEPT || event.eventType() == RETURN) {
                    var previous = graph.nodes.get(event.parentEventId());
                    valid(signed.digest().equals(previous.input().get("wireDigest"))
                            && previous.attemptId().equals(row.attemptId()));
                    covered.add(previous.id());
                }
                var call = calls.get(row.attemptId());
                if (!(signed.message() instanceof Result)) valid(signed.actor().equals(ORCHESTRATOR));
                switch (signed.message()) {
                    case Intent i -> {
                        IntakeLinks.intent(graph, event, i);
                        var m = protocol.mandate(i, run);
                        valid(call.start() == event
                                && m.expiresAt() >= call.ticket().expiresAt()
                                && m.scenario().equals(call.ticket().scenario())
                                && i.callee().equals(event.agentId())
                                && i.action().equals(event.action())
                                && RoleWire.digest(i.parameters())
                                        .equals(call.ticket().requestDigest()));
                    }
                    case Result r -> {
                        valid(signed.actor()
                                        .equals(AgentKeys.identity(call.ticket().callee()))
                                && call.digest().equals(r.ticketDigest()));
                        IntakeLinks.result(graph, call.start(), event, r);
                        if (r.content().containsKey("externalText")) {
                            var observation =
                                    event.eventType() == RETURN ? graph.nodes.get(event.parentEventId()) : event;
                            valid(covered.add(
                                    UUID.fromString(observation.input().get("deliveredInputId"))));
                        }
                        if (event.eventType() == FAILURE) {
                            valid(protocol.failureSource(call.ticket(), call.start(), r) == event.sourceType());
                        } else if (call.ticket().action().equals("SEARCH"))
                            protocol.merchant(call.ticket(), call.start(), r, "OK");
                        else valid(r.merchantReceipt() == null);
                        var receipt = protocol.open(
                                "result-receipt",
                                Envelope.JSON.readValue(row.response(), Envelope.class),
                                Receipt.class);
                        valid(receipt.equals(new Receipt(
                                graph.taskId,
                                row.attemptId(),
                                call.digest(),
                                event.id(),
                                event.eventHash(),
                                signed.digest())));
                    }
                    case Ack a ->
                        valid(event.eventType() == ACK
                                && call.digest().equals(a.ticketDigest())
                                && a.resultDigest().equals(event.output().get("resultDigest")));
                    case Ending end ->
                        valid(event.eventType() == RUN_END
                                && Objects.equals(end.mandateId(), row.mandateId())
                                && end.authorizationId().equals(event.authorizationId()));
                }
            }
            if (root.supportsSettlement()) {
                problem = "SETTLEMENT_PROOF";
                settlements.verify(graph, calls, covered);
            }
            for (var e : graph.timeline)
                if (!Set.of(ROOT, AUTHORIZE, PAYMENT_CONFIRM, REVOKE).contains(e.eventType())
                        && !covered.contains(e.id())) return "MISSING_MESSAGE:" + e.id();
            return null;
        } catch (RuntimeException invalid) {
            return problem;
        }
    }
}
