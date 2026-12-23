package com.agenttrust.remote;

import java.util.*;

final class SettlementWire {
    private SettlementWire() {}

    record Query(UUID taskId, UUID attemptId, UUID requestId, String ticketDigest, String requestDigest, UUID nonce) {}

    record Conclusion(
            UUID taskId,
            UUID attemptId,
            UUID requestId,
            String ticketDigest,
            String requestDigest,
            UUID authorizationId,
            int authorizationVersion,
            String action,
            UUID nonce,
            UUID conclusionId,
            String value,
            String reasonCode,
            String historyHash,
            long issuedAt,
            long expiresAt) {}

    record Execution(
            UUID taskId,
            UUID attemptId,
            UUID requestId,
            String ticketDigest,
            String requestDigest,
            UUID authorizationId,
            int authorizationVersion,
            String action,
            String conclusionDigest,
            Map<String, String> parameters,
            UUID executionId,
            long executedAt) {}

    record Acknowledgement(UUID taskId, UUID requestId, UUID executionId, UUID eventId, String receiptDigest) {}
}
