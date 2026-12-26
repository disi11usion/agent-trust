package com.agenttrust.ledger;

import java.util.*;

final class SettlementWire {
    static final long TTL_MILLIS = 2000;

    private SettlementWire() {}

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
