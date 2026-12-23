package com.agenttrust.remote;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.remote.IntakeProtocol.*;

import com.agenttrust.evidence.*;
import java.util.*;
import org.springframework.stereotype.Component;

/** Detached bytes are checked again even on a platform checkpoint cache hit. */
@Component
public record IntakeProofs(IntakeProtocol protocol, IntakeStore store) {
    record Binding(Evidence start, CallTicket ticket, String digest) {}

    Binding binding(EvidenceGraph graph, IntakeStore.Row row) {
        var start = graph.nodes.get(row.eventId());
        var registration = start.eventType() == RETRY ? start : graph.nodes.get(start.parentEventId());
        var ticket =
                protocol.open("call-ticket", Envelope.JSON.readValue(row.response(), Envelope.class), CallTicket.class);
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
        try {
            var root = graph.timeline.getFirst();
            valid("external".equals(root.output().get("flow"))
                    && com.agenttrust.procurement.ProcurementDomain.EXTERNAL_RULES.equals(
                            root.output().get("rulesVersion")));
            var rows = store.rows(graph.taskId);
            var calls = new HashMap<UUID, Binding>();
            var covered = new HashSet<UUID>();
            for (var row : rows) if (row.kind().equals("call-intent")) calls.put(row.attemptId(), binding(graph, row));
            for (var row : rows) {
                var event = graph.nodes.get(row.eventId());
                var signed = protocol.read(row.kind(), row.rawBody());
                valid(signed.message().taskId().equals(graph.taskId)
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
                        var m = protocol.mandate(i, graph.timeline.get(1));
                        valid(call.start() == event
                                && m.expiresAt() >= call.ticket().expiresAt()
                                && m.scenario().equals(call.ticket().scenario())
                                && i.callee().equals(event.agentId())
                                && i.action().equals(event.action())
                                && RoleWire.digest(i.parameters())
                                        .equals(call.ticket().requestDigest()));
                    }
                    case Result r -> {
                        valid(signed.actor().equals(call.ticket().callee())
                                && call.digest().equals(r.ticketDigest()));
                        IntakeLinks.result(graph, call.start(), event, r);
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
                    case RunEnd end ->
                        valid(event.eventType() == RUN_END
                                && end.authorizationId().equals(event.authorizationId()));
                }
            }
            return graph.timeline.stream()
                    .allMatch(e -> Set.of(ROOT, AUTHORIZE, REVOKE).contains(e.eventType()) || covered.contains(e.id()));
        } catch (RuntimeException invalid) {
            return false;
        }
    }
}
