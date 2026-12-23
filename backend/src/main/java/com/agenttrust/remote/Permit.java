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
                && "57".equals(root.output().get("intakeVersion"));
    }

    static Permit verify(IntakeProtocol protocol, Evidence grant, byte[] bytes) {
        valid(Canonical.sha256(bytes).equals(grant.input().get("mandateDigest")));
        var m = protocol.open("mandate", Envelope.JSON.readValue(bytes, Envelope.class), Permit.class);
        valid(grant.taskId().equals(m.taskId)
                && grant.authorizationId().equals(m.authorizationId)
                && grant.authorizationVersion() == m.authorizationVersion
                && (m.authorizationVersion == 1 ? "START" : "APPROVE").equals(m.purpose)
                && grant.input().get("target").equals(m.target)
                && grant.input().get("scenario").equals(m.scenario)
                && grant.output().get("required").equals(m.required)
                && grant.output().getOrDefault("intentType", "PURCHASE_PRODUCT").equals(m.intentType)
                && Long.toString(m.expiresAt).equals(grant.input().get("mandateExpires")));
        return m;
    }

    Mandate mandate() {
        return new Mandate(
                mandateId, taskId, authorizationId, authorizationVersion, purpose, target, scenario, expiresAt);
    }
}
