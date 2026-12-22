package com.agenttrust.evidence;

import java.time.*;
import java.time.temporal.ChronoUnit;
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

    public static final class Denied extends IllegalStateException {
        Denied(String code) {
            super(code);
        }
    }

    public static final class AuditFailure extends IllegalStateException {
        AuditFailure(RuntimeException cause) {
            super("AUDIT_WRITE_FAILED", cause);
        }
    }

    static RejectedAttempt sign(
            Evidence root,
            String domain,
            Evidence caller,
            Evidence grant,
            String agent,
            String action,
            Map<String, String> args,
            String code,
            PlatformKeys keys) {
        var row = new RejectedAttempt(
                root.taskId(),
                root.id(),
                UUID.randomUUID(),
                caller == null ? null : caller.id(),
                caller == null ? null : caller.eventHash(),
                agent,
                action,
                grant == null ? null : grant.authorizationId(),
                grant == null ? null : grant.authorizationVersion(),
                grant == null ? null : grant.eventHash(),
                Canonical.hash("attempt-request/v1", domain, agent, action, args),
                code,
                OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS),
                1,
                keys.keyId,
                null);
        return row.seal(keys.sign(row.checkpoint(root, domain)));
    }

    private RejectedAttempt seal(String proof) {
        return new RejectedAttempt(
                taskId,
                rootEventId,
                attemptId,
                callerEventId,
                callerEventHash,
                agentId,
                action,
                authorizationId,
                authorizationVersion,
                authorizationDigest,
                requestDigest,
                reasonCode,
                occurredAt,
                schemaVersion,
                keyId,
                proof);
    }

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
