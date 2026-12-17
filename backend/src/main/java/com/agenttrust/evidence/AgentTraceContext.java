package com.agenttrust.evidence;

import java.util.UUID;

public record AgentTraceContext(
        UUID taskId,
        UUID rootEventId,
        UUID currentEventId,
        UUID attemptId,
        UUID delegationId,
        UUID authorizationId,
        int authorizationVersion,
        String agentId,
        String chainHeadHash) {
    public void requireMatch(Evidence start) {
        if (!equals(from(start))) throw new IllegalStateException("Mismatched invocation context");
    }

    public static AgentTraceContext from(Evidence event) {
        return new AgentTraceContext(
                event.taskId(),
                event.rootEventId(),
                event.id(),
                event.attemptId(),
                event.delegationId(),
                event.authorizationId(),
                event.authorizationVersion(),
                event.agentId(),
                event.eventHash());
    }
}
