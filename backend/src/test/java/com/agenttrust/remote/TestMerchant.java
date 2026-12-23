package com.agenttrust.remote;

import static com.agenttrust.evidence.Canonical.sha256;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Independent ADR 0030 encoding. Agent-local failures have no merchant signature. */
final class TestMerchant {
    private TestMerchant() {}

    static Envelope receipt(UUID task, PurchaseDriver.Call call, Map<String, String> content, long issuedAt)
            throws Exception {
        var status = content.getOrDefault("error", "OK");
        if (!call.agent().startsWith("SearchAgent-")
                || !Set.of("OK", "NO_STOCK", "NO_QUOTE", "TIMEOUT").contains(status)) return null;
        String response = "AgentTrust/quote/v1\n" + status + "\n" + call.agent().substring("SearchAgent-".length())
                + "\nKB-1\n" + content.getOrDefault("priceMinor", "0");
        var proof = new MerchantReceipt(
                1,
                task,
                call.attempt(),
                call.agent(),
                call.digest(),
                call.ticket().get("requestDigest").asString(),
                sha256(response.getBytes(StandardCharsets.UTF_8)),
                issuedAt);
        return PurchaseDriver.sign("Merchant", "merchant-receipt", proof);
    }
}
