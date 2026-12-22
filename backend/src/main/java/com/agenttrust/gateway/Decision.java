package com.agenttrust.gateway;

import com.agenttrust.evidence.Canonical;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.trace.TraceReport.Finding;
import java.util.*;

public record Decision(
        UUID id,
        UUID eventId,
        String action,
        Verdict decision,
        String reasonCode,
        UUID firstDeviationEventId,
        String requestHash,
        @com.fasterxml.jackson.annotation.JsonIgnore List<Finding> findings) {
    public enum DetailStatus {
        ABSENT,
        UNSIGNED,
        VERIFIED,
        MISMATCH,
        UNVERIFIED
    }

    // Stable tuple order includes nulls, array order and supporting evidence, independent of JSONB key order.
    public static String detailsHash(UUID first, List<Finding> findings) {
        return Canonical.hash(
                "verdict-details-v1",
                first,
                findings.stream()
                        .map(f -> Arrays.asList(
                                f.code(),
                                f.eventId(),
                                f.expected(),
                                f.actual(),
                                f.agentId(),
                                f.affectedFields(),
                                f.evidenceIds()))
                        .toList());
    }

    public static DetailStatus details(Decision row, Evidence verdict) {
        if (row == null || verdict == null) return DetailStatus.UNVERIFIED;
        String hash = verdict.output().get("detailsHash");
        if (hash == null) return DetailStatus.UNSIGNED;
        return row.findings() != null && hash.equals(detailsHash(row.firstDeviationEventId(), row.findings()))
                ? DetailStatus.VERIFIED
                : DetailStatus.MISMATCH;
    }

    public Assessment original(Evidence verdict) {
        return details(this, verdict) == DetailStatus.VERIFIED
                ? new Assessment(decision, reasonCode, firstDeviationEventId, findings)
                : new Assessment(decision, reasonCode, null, List.of());
    }

    /** Whether the stored decision row and the signed VERDICT event describe the same ruling on the request. */
    public static boolean matches(Evidence request, Decision decision, Evidence verdict) {
        if (request == null || verdict == null || decision == null) return false;
        if (details(decision, verdict) == DetailStatus.MISMATCH) return false;
        if (decision.decision() != Verdict.DENY
                && (decision.firstDeviationEventId() != null
                        || decision.findings() == null
                        || !decision.findings().isEmpty())) return false;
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
