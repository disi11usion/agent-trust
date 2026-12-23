package com.agenttrust.remote;

import static com.agenttrust.remote.Envelope.JSON;

import com.agenttrust.evidence.*;
import java.util.*;
import org.springframework.stereotype.Component;

/** Only the unsigned outer wrapper is decoded before signature verification. */
@Component
record IntakeProtocol(AgentKeys keys, PlatformKeys platform, VerifiedEnvelopes signatures) {
    @org.springframework.beans.factory.annotation.Autowired
    IntakeProtocol(AgentKeys keys, PlatformKeys platform) {
        this(keys, platform, new VerifiedEnvelopes(0));
    }

    static final String ORCHESTRATOR = "Orchestrator";

    record Mandate(
            UUID mandateId,
            UUID taskId,
            UUID authorizationId,
            int authorizationVersion,
            String purpose,
            String target,
            String scenario,
            long expiresAt) {}

    sealed interface Message {
        UUID taskId();

        UUID attemptId();
    }

    record Intent(
            UUID taskId,
            UUID attemptId,
            String callee,
            String action,
            List<Map<String, String>> parameters,
            List<UUID> upstream,
            UUID retryOf,
            tools.jackson.databind.JsonNode mandate)
            implements Message {}

    record CallTicket(
            UUID taskId,
            UUID attemptId,
            UUID authorizationId,
            int authorizationVersion,
            UUID eventId,
            String eventHash,
            String caller,
            String callee,
            String action,
            String requestDigest,
            boolean inScope,
            String scenario,
            long issuedAt,
            long expiresAt) {}

    record Result(
            UUID taskId,
            UUID attemptId,
            String ticketDigest,
            List<UUID> used,
            Map<String, String> content,
            long completedAt,
            Envelope merchantReceipt)
            implements Message {}

    record Ack(UUID taskId, UUID attemptId, String ticketDigest, String resultDigest) implements Message {}

    sealed interface Ending extends Message {
        UUID authorizationId();

        String status();

        String reason();

        default UUID mandateId() {
            return null;
        }
    }

    record End58(UUID taskId, UUID authorizationId, UUID mandateId, String status, String reason) implements Ending {
        public UUID attemptId() {
            return mandateId;
        }
    }

    record RunEnd(UUID taskId, UUID authorizationId, String status, String reason) implements Ending {
        public UUID attemptId() {
            return taskId;
        }
    }

    record Receipt(
            UUID taskId, UUID attemptId, String ticketDigest, UUID eventId, String eventHash, String resultDigest) {}

    record Signed(String kind, String actor, Message message, byte[] raw) {
        String digest() {
            return Canonical.sha256(raw);
        }
    }

    static final class Reject extends RuntimeException {
        final int status;

        Reject(int status, String reason) {
            super(reason);
            this.status = status;
        }
    }

    static void check(boolean ok, int status, String reason) {
        if (!ok) throw new Reject(status, reason);
    }

    static void valid(boolean ok) {
        check(ok, 400, "MALFORMED");
    }

    static boolean validText(String value) {
        return value != null
                && value.indexOf(0) < 0
                && java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(value);
    }

    Signed read(String kind, byte[] raw) {
        String actor;
        byte[] payload;
        try {
            var env = JSON.readValue(raw, Envelope.class);
            actor = keys.signer(env.keyId());
            payload = signatures.agent(kind, env, keys.get(actor, env.keyId()));
        } catch (RuntimeException invalid) {
            throw new Reject(401, "SIGNATURE");
        }
        try {
            Message message = switch (kind) {
                case "call-intent" -> JSON.readValue(payload, Intent.class);
                case "agent-result" -> JSON.readValue(payload, Result.class);
                case "call-ack" -> JSON.readValue(payload, Ack.class);
                case "run-end" ->
                    JSON.readTree(payload).has("mandateId")
                            ? JSON.readValue(payload, End58.class)
                            : JSON.readValue(payload, RunEnd.class);
                default -> throw new IllegalArgumentException();
            };
            Objects.requireNonNull(message.taskId());
            Objects.requireNonNull(message.attemptId());
            return new Signed(kind, actor, message, raw);
        } catch (RuntimeException invalid) {
            throw new Reject(400, "MALFORMED");
        }
    }

    byte[] sign(String kind, Object value) {
        var raw = JSON.writeValueAsBytes(value);
        return JSON.writeValueAsBytes(new Envelope(
                Base64.getEncoder().encodeToString(raw), platform.keyId, platform.signEnvelope(kind, raw)));
    }

    <T> T open(String kind, Envelope envelope, Class<T> type) {
        return JSON.readValue(signatures.platform(kind, envelope, platform), type);
    }

    Mandate mandate(Intent intent, Evidence grant) {
        try {
            if (grant.input().containsKey("mandateDigest")) {
                check(intent.mandate().isString(), 403, "MANDATE");
                return Permit.verify(
                                this,
                                grant,
                                Base64.getDecoder().decode(intent.mandate().asString()))
                        .mandate();
            }
            var m = open("mandate", JSON.treeToValue(intent.mandate(), Envelope.class), Mandate.class);
            if (m.mandateId() != null
                    && grant.taskId().equals(m.taskId())
                    && grant.authorizationId().equals(m.authorizationId())
                    && grant.authorizationVersion() == m.authorizationVersion()
                    && "START".equals(m.purpose())
                    && "".equals(m.target())
                    && com.agenttrust.procurement.demo.Scenario.valueOf(m.scenario()) != null) return m;
        } catch (RuntimeException invalid) {
            throw new Reject(403, "MANDATE");
        }
        throw new Reject(403, "MANDATE");
    }

    Evidence.Source failureSource(CallTicket ticket, Evidence start, Result result) {
        var error = result.content().get("error");
        if (result.merchantReceipt() == null
                && (("SCHEDULE".equals(ticket.action()) && "NO_COMMON_SLOT".equals(error))
                        || ("LOOKUP".equals(ticket.action()) && "INVALID_TOOL_RESULT".equals(error))))
            return Evidence.Source.AGENT_GENERATED;
        if ("SEARCH".equals(ticket.action())
                && Set.of("NO_STOCK", "NO_QUOTE", "TIMEOUT").contains(error)) {
            merchant(ticket, start, result, error);
            return Evidence.Source.TRUSTED_TOOL;
        }
        check(
                result.merchantReceipt() == null
                        && Set.of("RESULT_UNKNOWN", "FAILED").contains(error),
                403,
                "MERCHANT");
        return Evidence.Source.AGENT_GENERATED;
    }

    void merchant(CallTicket ticket, Evidence start, Result result, String status) {
        try {
            var env = result.merchantReceipt();
            var raw = signatures.agent("merchant-receipt", env, keys.get(AgentKeys.MERCHANT, env.keyId()));
            var receipt = JSON.readValue(raw, MerchantReceipt.class);
            // Failures have no price fields. Recover the catalog identity from the signed start.
            String price = "OK".equals(status) ? result.content().get("priceMinor") : "0";
            String digest = MerchantReceipt.quoteDigest(
                    status, start.input().get("merchantId"), start.input().get("productId"), price);
            var expected = new MerchantReceipt(
                    1,
                    result.taskId(),
                    result.attemptId(),
                    ticket.callee(),
                    result.ticketDigest(),
                    ticket.requestDigest(),
                    digest,
                    receipt.issuedAt());
            if (expected.equals(receipt)
                    && receipt.issuedAt() >= ticket.issuedAt()
                    && receipt.issuedAt() <= result.completedAt()) return;
        } catch (RuntimeException invalid) {
            throw new Reject(403, "MERCHANT");
        }
        throw new Reject(403, "MERCHANT");
    }
}
