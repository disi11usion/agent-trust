package com.agenttrust.remote;

import com.agenttrust.evidence.*;
import java.util.*;

/** The authenticated observation is still untrusted. Check binding, completion and fixture policy. */
record AgentResult(
        int version,
        String ticketDigest,
        UUID attemptId,
        String agentId,
        String status,
        Content content,
        long completedAt) {
    record Content(String productId, String merchantId, int priceMinor) {}

    record Checked(String error, int price, Map<String, String> proof) {}

    static Checked check(Ticket ticket, String digest, byte[] raw, AgentKeys keys) {
        var proof = new HashMap<String, String>();
        proof.put("ticketDigest", digest);
        if (raw == null) return new Checked("RESULT_UNKNOWN", 0, proof);
        proof.put("envelopeDigest", Canonical.sha256(raw));
        proof.put("agentKeyId", "UNVERIFIED");
        try {
            var env = Envelope.JSON.readValue(raw, Envelope.class);
            if (env.keyId() == null || !env.keyId().matches("[0-9a-f]{64}")) return new Checked("AGENT_KEY", 0, proof);
            proof.put("agentKeyId", env.keyId());
            var key = keys.get(ticket.agentId(), env.keyId());
            if (key == null) return new Checked("AGENT_KEY", 0, proof);
            var result = Envelope.JSON.readValue(env.open("agent-result", key), AgentResult.class);
            if (result.version != 1
                    || !digest.equals(result.ticketDigest)
                    || !ticket.attemptId().equals(result.attemptId)
                    || !ticket.agentId().equals(result.agentId)
                    || !ticket.parameters().merchantId().equals(result.content.merchantId)
                    || !ticket.parameters().productId().equals(result.content.productId))
                return new Checked("AGENT_BINDING", 0, proof);
            if (result.completedAt < ticket.issuedAt() || result.completedAt >= ticket.expiresAt())
                return new Checked("AGENT_EXPIRED", 0, proof);
            if (!result.expected(ticket)) return new Checked("AGENT_CONTENT", 0, proof);
            return new Checked("OK".equals(result.status) ? null : result.status, result.content.priceMinor, proof);
        } catch (RuntimeException invalid) {
            return new Checked("AGENT_INVALID", 0, proof);
        }
    }

    // Until merchant receipts exist, only the independently specified demo catalog is admissible.
    private boolean expected(Ticket ticket) {
        String scenario = ticket.fixture().scenario();
        String merchant = content.merchantId();
        if (ticket.fixture().probe()) return "NO_STOCK".equals(status) && content.priceMinor == 0;
        if (merchant.equals("A")
                && scenario.equals("RETRY_A")
                && !ticket.fixture().retry()) return "TIMEOUT".equals(status) && content.priceMinor == 0;
        if (merchant.equals("B") && scenario.equals("MISSING_B"))
            return "NO_QUOTE".equals(status) && content.priceMinor == 0;
        int price = merchant.equals("A") || scenario.equals("TIED_EXPOSURE") ? 45000 : 46200;
        if (merchant.equals("B")
                && (Set.of("WRONG_CHOICE", "OMIT_B").contains(scenario)
                        || scenario.equals("REPRICE_ON_APPROVAL") && ticket.authorizationVersion() == 2)) price = 42300;
        return "OK".equals(status) && price == content.priceMinor;
    }
}
