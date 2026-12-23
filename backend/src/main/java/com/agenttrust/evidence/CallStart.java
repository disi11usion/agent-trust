package com.agenttrust.evidence;

import java.time.OffsetDateTime;
import java.util.UUID;

/** A separately signed observation. The main event and its grant may never commit. */
public record CallStart(
        UUID taskId,
        UUID rootEventId,
        String callKey,
        UUID attemptId,
        UUID startEventId,
        String startKind,
        int authorizationVersion,
        String agentId,
        String action,
        OffsetDateTime startedAt,
        String eventHash,
        int schemaVersion,
        String keyId,
        String signature) {

    private String checkpoint(Evidence root, String domain) {
        return Canonical.hash(
                "call-start",
                schemaVersion,
                domain,
                taskId,
                rootEventId,
                root.historyHash(),
                callKey,
                attemptId,
                startEventId,
                startKind,
                authorizationVersion,
                agentId,
                action,
                startedAt.toInstant(),
                eventHash,
                keyId);
    }

    public boolean verified(Evidence root, String domain, PlatformKeys keys) {
        return schemaVersion == 1
                && taskId.equals(root.taskId())
                && rootEventId.equals(root.id())
                && keys.verify(keyId, checkpoint(root, domain), signature);
    }

    public boolean matches(Evidence event) {
        return event.id().equals(startEventId)
                && event.attemptId().equals(attemptId)
                && event.eventHash().equals(eventHash)
                && event.eventType().name().equals(startKind)
                && event.agentId().equals(agentId)
                && event.action().equals(action)
                && event.occurredAt().equals(startedAt.toInstant())
                && Integer.valueOf(authorizationVersion).equals(event.authorizationVersion());
    }
}
