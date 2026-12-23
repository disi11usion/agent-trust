package com.agenttrust.remote;

import static com.agenttrust.remote.IntakeProtocol.*;

import com.agenttrust.evidence.*;
import java.util.*;

/** The exact signed bytes are pinned by AUTHORIZE and returned unchanged on retries. */
record Permit(
        UUID mandateId,
        UUID taskId,
        UUID authorizationId,
        int authorizationVersion,
        String purpose,
        String target,
        String scenario,
        long expiresAt,
        String required,
        String intentType) {
    static boolean managed(Evidence root) {
        return root.schemaVersion() == Evidence.EXTERNAL
                && ("57".equals(root.output().get("intakeVersion")) || settlement(root));
    }

    static boolean settlement(Evidence root) {
        return root.schemaVersion() == Evidence.EXTERNAL
                && ("58".equals(root.output().get("intakeVersion"))
                        || "59".equals(root.output().get("intakeVersion")));
    }

    byte[] issue(IntakeProtocol protocol, Map<String, String> parameters) {
        var body = (tools.jackson.databind.node.ObjectNode) Envelope.JSON.valueToTree(this);
        body.put("intakeVersion", "BOOK_MEETING".equals(intentType) ? 59 : 58);
        body.set("parameters", Envelope.JSON.valueToTree(parameters));
        return protocol.sign("mandate", body);
    }

    static Evidence current(List<Evidence> events) {
        return events.reversed().stream()
                .filter(e -> e.eventType() == Evidence.Kind.AUTHORIZE || e.eventType() == Evidence.Kind.PAYMENT_CONFIRM)
                .findFirst()
                .orElseThrow();
    }

    static UUID id(Evidence grant) {
        var id = grant.input().get("mandateId");
        return id == null ? null : UUID.fromString(id);
    }

    static Permit verify(IntakeProtocol protocol, Evidence grant, byte[] bytes) {
        valid(Canonical.sha256(bytes).equals(grant.input().get("mandateDigest")));
        var body = protocol.open(
                "mandate",
                Envelope.JSON.readValue(bytes, Envelope.class),
                tools.jackson.databind.node.ObjectNode.class);
        boolean payment = grant.eventType() == Evidence.Kind.PAYMENT_CONFIRM;
        boolean meeting = "BOOK_MEETING".equals(body.path("intentType").asString());
        if (id(grant) != null) {
            valid(body.remove("intakeVersion").asInt() == (meeting ? 59 : 58));
            var values = body.remove("parameters");
            if (meeting)
                valid(!payment && values.equals(Envelope.JSON.valueToTree(MeetingEvidence.scope(grant.output()))));
            else
                valid(values.isObject()
                        && (payment ? values.equals(Envelope.JSON.valueToTree(grant.output())) : values.isEmpty()));
        }
        var m = Envelope.JSON.treeToValue(body, Permit.class);
        valid(id(grant) == null || id(grant).equals(m.mandateId));
        valid(grant.taskId().equals(m.taskId)
                && grant.authorizationId().equals(m.authorizationId)
                && grant.authorizationVersion() == m.authorizationVersion
                && (payment ? "PAYMENT" : m.authorizationVersion == 1 ? "START" : "APPROVE").equals(m.purpose)
                && grant.input().get("target").equals(m.target)
                && grant.input().get("scenario").equals(m.scenario)
                && (payment ? grant.input() : grant.output())
                        .get(meeting ? "attendees" : "required")
                        .equals(m.required)
                && grant.output()
                        .getOrDefault("intentType", meeting ? "BOOK_MEETING" : "PURCHASE_PRODUCT")
                        .equals(m.intentType)
                && Long.toString(m.expiresAt).equals(grant.input().get("mandateExpires")));
        return m;
    }

    Mandate mandate() {
        return new Mandate(
                mandateId, taskId, authorizationId, authorizationVersion, purpose, target, scenario, expiresAt);
    }
}
