package com.agenttrust.evidence;

import java.time.*;
import java.util.*;

/** The attempt id also identifies the rejection. Domain and ROOT hash come from verified history. */
public record RejectedAttempt(
        UUID taskId,
        UUID rootEventId,
        UUID attemptId,
        UUID callerEventId,
        String callerEventHash,
        String agentId,
        String action,
        UUID authorizationId,
        Integer authorizationVersion,
        String authorizationDigest,
        String requestDigest,
        String reasonCode,
        OffsetDateTime occurredAt,
        int schemaVersion,
        String keyId,
        String signature) {
    public static final String STAGE = "BEFORE_ACCEPT";

    private String checkpoint(Evidence root, String domain) {
        return Canonical.hash(
                "rejected-attempt/v1",
                schemaVersion,
                domain,
                taskId,
                rootEventId,
                root.historyHash(),
                attemptId,
                callerEventId,
                callerEventHash,
                agentId,
                action,
                authorizationId,
                authorizationVersion,
                authorizationDigest,
                requestDigest,
                STAGE,
                reasonCode,
                occurredAt.toInstant(),
                keyId);
    }

    public boolean verified(Evidence root, String domain, PlatformKeys keys) {
        return schemaVersion == 1
                && taskId.equals(root.taskId())
                && rootEventId.equals(root.id())
                && keys.verify(keyId, checkpoint(root, domain), signature);
    }
}
