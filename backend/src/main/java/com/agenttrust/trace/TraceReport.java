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
        List<RiskSignal> riskSignals,
        String requestHash,
        String evidenceSnapshot,
        Map<String, List<UUID>> parameterPaths,

        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
        Map<UUID, CallState> callStates) {
    public enum CallState {
        PENDING,
        MATCHED,
        UNCONFIRMED,
        UNREPORTED,
        MISMATCH,
        UNKNOWN
    }

    public record Finding(
            String code,
            UUID eventId,
            String expected,
            String actual,
            String agentId,
            List<String> affectedFields,
            List<UUID> evidenceIds) {
        public Finding(String code, UUID eventId, String expected, String actual, String... fields) {
            this(code, eventId, expected, actual, null, List.of(fields), List.of());
        }

        public Finding locate(Evidence event, List<Edge> dependencies, Map<String, List<UUID>> paths) {
            if (event == null || !evidenceIds.isEmpty()) return this;
            var support = new LinkedHashSet<UUID>();
            support.add(event.id());
            for (var edge : dependencies) support.add(edge.upstreamId());
            if (expected != null && event.eventType() == Kind.DECISION && code.startsWith("OMITTED_"))
                support.add(UUID.fromString(expected));
            var impacted = new TreeSet<String>(affectedFields);
            if (impacted.isEmpty()) {
                for (var entry : paths.entrySet()) {
                    if (entry.getValue().contains(event.id()) && code.endsWith("_" + entry.getKey()))
                        impacted.add(entry.getKey());
                }
            }
            return new Finding(
                    code, eventId, expected, actual, event.agentId(), List.copyOf(impacted), List.copyOf(support));
        }
    }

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
