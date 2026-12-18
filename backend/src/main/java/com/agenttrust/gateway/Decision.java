package com.agenttrust.gateway;

import com.agenttrust.evidence.Evidence;
import java.util.UUID;

public record Decision(
        UUID id,
        UUID eventId,
        String action,
        Verdict decision,
        String reasonCode,
        UUID firstDeviationEventId,
        String requestHash,
        @com.fasterxml.jackson.annotation.JsonIgnore int findingCount) {
    /** Whether the stored decision row and the signed VERDICT event describe the same ruling on the request. */
    public static boolean matches(Evidence request, Decision decision, Evidence verdict) {
        if (request == null || verdict == null || decision == null) return false;
        if (decision.decision() != Verdict.DENY
                && (decision.firstDeviationEventId() != null || decision.findingCount() != 0)) return false;
        var proof = verdict.output();
        return request.action().equals(decision.action())
                && request.action().equals(verdict.action())
                && request.id().equals(verdict.parentEventId())
                && request.id().equals(decision.eventId())
                && decision.id().toString().equals(proof.get("decisionId"))
                && decision.requestHash() != null
                && decision.requestHash().equals(request.requestHash())
                && decision.requestHash().equals(proof.get("requestHash"))
                && decision.decision().name().equals(proof.get("decision"))
                && decision.reasonCode().equals(proof.get("reason"));
    }
}
