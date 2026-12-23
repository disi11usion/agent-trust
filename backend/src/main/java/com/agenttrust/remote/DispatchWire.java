package com.agenttrust.remote;

import static com.agenttrust.remote.Envelope.JSON;
import static com.agenttrust.remote.IntakeProtocol.*;

import com.agenttrust.evidence.*;
import java.util.UUID;
import tools.jackson.databind.node.ObjectNode;

/** Bind the caller's ordered inputs and retry reference without changing the original schema-3 fixtures. */
final class DispatchWire {
    private DispatchWire() {}

    static byte[] sign(IntakeProtocol protocol, Evidence root, CallTicket ticket, Intent intent, UUID mandate) {
        if (!Permit.managed(root)) return protocol.sign("call-ticket", ticket);
        ObjectNode body = (ObjectNode) JSON.valueToTree(ticket);
        if (mandate != null) body.put("mandateId", mandate.toString());
        body.set("upstream", JSON.valueToTree(intent.upstream()));
        body.set("retryOf", JSON.valueToTree(intent.retryOf()));
        return protocol.sign("call-ticket", body);
    }

    static CallTicket read(IntakeProtocol protocol, IntakeStore.Row row, EvidenceGraph graph, Evidence start) {
        var env = JSON.readValue(row.response(), Envelope.class);
        if (!Permit.managed(graph.timeline.getFirst())) return protocol.open("call-ticket", env, CallTicket.class);
        var body = protocol.open("call-ticket", env, ObjectNode.class);
        valid(body.has("retryOf")
                && body.has("upstream")
                && body.get("upstream").toString().equals(start.input().get("provided")));
        valid(
                start.eventType() == Evidence.Kind.RETRY
                        ? start.parentEventId()
                                .toString()
                                .equals(body.get("retryOf").asString())
                        : body.get("retryOf").isNull());
        if (Permit.settlement(graph.timeline.getFirst()))
            valid(row.mandateId().toString().equals(body.remove("mandateId").asString()));
        body.remove("retryOf");
        body.remove("upstream");
        return JSON.treeToValue(body, CallTicket.class);
    }
}
