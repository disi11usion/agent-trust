package com.agenttrust.evidence;

import java.time.Instant;
import java.util.*;

public record Evidence(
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
    public Evidence {
        input = Map.copyOf(input);
        output = Map.copyOf(output);
    }

    public static final int SCHEMA = 2;
    public static final int EXTERNAL = 3;

    public record Ref(Relation kind, Evidence from) {}

    /** Older roots have no version. Never infer execution support from the current configuration. */
    public boolean supportsSettlement() {
        return procurementRun() || calendarRun();
    }

    public boolean procurementRun() {
        return schemaVersion == EXTERNAL && "58".equals(output.get("intakeVersion"));
    }

    public boolean calendarRun() {
        return schemaVersion == EXTERNAL && "59".equals(output.get("intakeVersion"));
    }

    public boolean hasMandates() {
        return supportsSettlement() || schemaVersion == EXTERNAL && "57".equals(output.get("intakeVersion"));
    }

    public enum Kind {
        ROOT,
        AUTHORIZE,
        PAYMENT_CONFIRM,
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
        ACK,
        RUN_END,
        CANCEL
    }

    public enum Source {
        USER_CONFIRMED,
        TRUSTED_PLATFORM,
        TRUSTED_TOOL,
        EXTERNAL_UNTRUSTED,
        AGENT_GENERATED,
        DERIVED,
        UNKNOWN
    }

    public enum Relation {
        INVOCATION,
        AUTHORIZATION,
        DATA,
        DECISION,
        RETRY_OF,
        REPLAN_OF
    }

    public record Edge(UUID eventId, UUID upstreamId, Relation kind) {}

    public String domain() {
        return switch (eventType) {
            case AUTHORIZE -> "authorization";
            case EXEC_REQ -> "request";
            default -> "checkpoint";
        };
    }

    public String requestHash() {
        return Canonical.hash("command", taskId, id, agentId, authorizationId, authorizationVersion, action, output);
    }

    public String digest(List<Edge> edges, Map<UUID, Evidence> upstream) {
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

    public String checkpoint(String hash, String history, String authHash, String signer, String profile) {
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
                profile,
                signer,
                occurredAt);
    }

    public Evidence sealed(String hash, String history, String signer, String proof) {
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
