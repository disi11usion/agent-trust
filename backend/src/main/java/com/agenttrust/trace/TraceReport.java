package com.agenttrust.trace;

import static com.agenttrust.evidence.Evidence.*;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceVerifier;
import java.util.*;

public record TraceReport(
        UUID taskId,
        UUID currentEventId,
        Status reconstructionStatus,
        Evidence root,
        Evidence authorization,
        Evidence current,
        List<Evidence> executionTimeline,
        List<Edge> fullGraph,
        Set<UUID> causalNodes,
        List<Edge> causalGraph,
        List<UUID> sideBranches,
        List<UUID> retryHistory,
        List<UUID> taskEvolution,
        Set<String> participants,
        List<Lineage> parameterLineage,
        EvidenceVerifier.Integrity integrity,
        boolean businessCompleteness,
        List<String> missingEvidence,
        List<Finding> anomalies,
        String requestHash,
        String evidenceSnapshot,
        Map<String, List<UUID>> parameterPaths) {
    public record Finding(String code, UUID eventId, String expected, String actual) {}

    public record Origin(UUID eventId, String field, String value, Source sourceType) {}

    public record Lineage(
            UUID eventId,
            String field,
            String value,
            List<Origin> sources,
            String transformation,
            Verification verification) {}

    public enum Status {
        COMPLETE,
        PARTIAL,
        INVALID
    }

    public enum Verification {
        VERIFIED,
        MISMATCH,
        UNVERIFIED
    }
}
