package com.agenttrust.remote;

import java.util.*;

/** References only this report. A difference is an observation, never an attribution of intent. */
record DriftAnalysis(
        UUID focusEventId,
        UUID executionRequestEventId,
        Integer authorizationVersion,
        List<String> roots,
        List<String> firstDrifts,
        List<Observation> observations,
        List<String> pathNodeIds,
        List<Impact> affectedFields,
        List<UUID> affectedCalls,
        List<UUID> affectedExecutions,
        List<CallDifference> callDifferences,
        List<FieldGraph.Issue> boundaries,
        boolean unlocalizedVerdict) {

    enum Stage {
        TRANSFER,
        RESULT
    }

    enum Outcome {
        CHANGED,
        REPEATED,
        RESTORED,
        CHANGED_AGAIN,
        COMPUTED,
        REGISTRATION_ONLY
    }

    enum Mode {
        CHANGED,
        VALUE,
        DECLARED,
        INTERRUPTED
    }

    record Observation(
            String id,
            Stage stage,
            UUID eventId,
            String signer,
            UUID callEventId,
            UUID attemptId,
            String caller,
            String callee,
            String sourceNodeId,
            UUID sourceEventId,
            String sourceField,
            String targetNodeId,
            UUID resultEventId,
            String resultField,
            String reporter,
            String original,
            String forwarded,
            String actual,
            boolean sensitive,
            Outcome outcome) {}

    record Impact(String nodeId, Mode mode) {}

    record CallDifference(UUID callEventId, UUID sourceEventId, String field) {}
}
