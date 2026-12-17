package com.agenttrust.trace;

import java.time.Instant;
import java.util.*;

record Evidence(
        UUID id,
        UUID taskId,
        UUID rootEventId,
        long eventNo,
        Kind eventType,
        String agentId,
        UUID parentEventId,
        UUID attemptId,
        UUID delegationId,
        UUID authorizationId,
        Integer authorizationVersion,
        String action,
        Map<String, String> input,
        Map<String, String> output,
        Source sourceType,
        String status,
        Instant occurredAt,
        int schemaVersion,
        String eventHash,
        String historyHash,
        String keyId,
        String signature) {
    Evidence {
        input = Map.copyOf(input);
        output = Map.copyOf(output);
    }

    static final int SCHEMA = 2;

    enum Kind {
        ROOT,
        AUTHORIZE,
        DELEGATE,
        ACCEPT,
        INGEST,
        DECISION,
        RETURN,
        EXEC_REQ,
        VERDICT,
        EXEC_RESULT,
        FAILURE,
        RETRY,
        REPLAN,
        REVOKE,
        CANCEL
    }

    enum Source {
        USER_CONFIRMED,
        TRUSTED_PLATFORM,
        TRUSTED_TOOL,
        EXTERNAL_UNTRUSTED,
        AGENT_GENERATED,
        DERIVED,
        UNKNOWN
    }

    enum Relation {
        INVOCATION,
        AUTHORIZATION,
        DATA,
        DECISION,
        RETRY_OF,
        REPLAN_OF
    }

    record Edge(UUID eventId, UUID upstreamId, Relation kind) {}

    String domain() {
        return switch (eventType) {
            case AUTHORIZE -> "authorization";
            case EXEC_REQ -> "request";
            default -> "checkpoint";
        };
    }

    String requestHash() {
        return Canonical.hash("command", taskId, id, agentId, authorizationId, authorizationVersion, action, output);
    }

    String digest(List<Edge> edges, Map<UUID, Evidence> upstream) {
        var inputs = edges.stream()
                .map(edge -> Canonical.hash(
                        "dependency",
                        edge.kind(),
                        edge.upstreamId(),
                        upstream.get(edge.upstreamId()).eventHash()))
                .sorted()
                .toList();
        return Canonical.hash(
                "event",
                schemaVersion,
                taskId,
                id,
                rootEventId,
                eventNo,
                eventType,
                agentId,
                parentEventId,
                attemptId,
                delegationId,
                authorizationId,
                authorizationVersion,
                action,
                input,
                output,
                sourceType,
                status,
                occurredAt,
                inputs);
    }

    String checkpoint(String hash, String history, String authHash, String signer) {
        return Canonical.hash(
                domain(),
                schemaVersion,
                taskId,
                rootEventId,
                id,
                eventNo,
                eventType,
                authorizationId,
                authorizationVersion,
                authHash,
                hash,
                history,
                action,
                requestHash(),
                "procurement-v1",
                signer,
                occurredAt);
    }

    Evidence sealed(String hash, String history, String signer, String proof) {
        return new Evidence(
                id,
                taskId,
                rootEventId,
                eventNo,
                eventType,
                agentId,
                parentEventId,
                attemptId,
                delegationId,
                authorizationId,
                authorizationVersion,
                action,
                input,
                output,
                sourceType,
                status,
                occurredAt,
                schemaVersion,
                hash,
                history,
                signer,
                proof);
    }
}
