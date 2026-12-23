package com.agenttrust.remote;

import com.agenttrust.evidence.Canonical;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Merchant attestations have a separate signing domain and key set from search agents. */
record MerchantReceipt(
        int version,
        UUID taskId,
        UUID attemptId,
        String agentId,
        String ticketDigest,
        String requestDigest,
        String responseDigest,
        long issuedAt) {
    static String quoteDigest(String status, String merchant, String product, String price) {
        String text = String.join("\n", "AgentTrust/quote/v1", status, merchant, product, price);
        return Canonical.sha256(text.getBytes(StandardCharsets.UTF_8));
    }

    static String check(
            Envelope envelope, Ticket ticket, AgentResult result, AgentKeys keys, Map<String, String> proof) {
        try {
            if (envelope == null) return "MERCHANT_RECEIPT_MISSING";
            byte[] raw = envelope.open("merchant-receipt", keys.get(AgentKeys.MERCHANT, envelope.keyId()));
            var receipt = Envelope.JSON.readValue(raw, MerchantReceipt.class);
            if (receipt.version != 1
                    || !ticket.taskId().equals(receipt.taskId)
                    || !ticket.attemptId().equals(receipt.attemptId)
                    || !ticket.agentId().equals(receipt.agentId)
                    || !result.ticketDigest().equals(receipt.ticketDigest)
                    || !ticket.requestDigest().equals(receipt.requestDigest)
                    || receipt.issuedAt < ticket.issuedAt()
                    || receipt.issuedAt > result.completedAt()) return "MERCHANT_BINDING";
            var content = result.content();
            int price = content.priceMinor();
            boolean valid = switch (result.status()) {
                case "OK" -> price > 0;
                case "NO_STOCK", "NO_QUOTE", "TIMEOUT" -> price == 0;
                default -> false;
            };
            String digest =
                    quoteDigest(result.status(), content.merchantId(), content.productId(), Integer.toString(price));
            if (!valid || !digest.equals(receipt.responseDigest)) return "MERCHANT_CONTENT";
            proof.put("merchantKeyId", envelope.keyId());
            proof.put("merchantIssuedAt", Long.toString(receipt.issuedAt));
            proof.put("merchantReceiptDigest", Canonical.sha256(raw));
            proof.put("responseDigest", digest);
            return null;
        } catch (RuntimeException malformed) {
            return "MERCHANT_INVALID";
        }
    }
}
