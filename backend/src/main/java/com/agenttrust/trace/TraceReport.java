package com.agenttrust.trace;

import static com.agenttrust.trace.Evidence.*;

import java.util.*;

record TraceReport(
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
    record Finding(String code, UUID eventId, String expected, String actual) {}

    record Origin(UUID eventId, String field, String value, Source sourceType) {}

    record Lineage(
            UUID eventId,
            String field,
            String value,
            List<Origin> sources,
            String transformation,
            Verification verification) {}

    enum Status {
        COMPLETE,
        PARTIAL,
        INVALID
    }

    enum Verification {
        VERIFIED,
        MISMATCH,
        UNVERIFIED
    }
}
