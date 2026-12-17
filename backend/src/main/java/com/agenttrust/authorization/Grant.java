package com.agenttrust.authorization;

import com.agenttrust.evidence.Evidence;
import java.time.Instant;
import java.util.*;

public record Grant(
        UUID id,
        UUID taskId,
        String userId,
        int version,
        int intentVersion,
        String actions,
        Long maximumBudget,
        String currency,
        int quantity,
        int executions,
        Instant confirmed,
        Instant expires,
        Instant revoked) {
    public Map<String, String> snapshot(Intent intent, Evidence candidate) {
        var values = new HashMap<>(Map.ofEntries(
                Map.entry("user", userId),
                Map.entry("actions", actions),
                Map.entry("currency", currency),
                Map.entry("quantity", Integer.toString(quantity)),
                Map.entry("executions", Integer.toString(executions)),
                Map.entry("intentVersion", Integer.toString(intentVersion)),
                Map.entry("required", intent.required()),
                Map.entry("productId", "KB-1"),
                Map.entry("selection", "LOWEST_TOTAL"),
                Map.entry("confirmed", confirmed.toString()),
                Map.entry("expires", expires.toString())));
        if (maximumBudget != null) values.put("maximumBudget", maximumBudget.toString());
        if (intent.type() != Intent.Type.PURCHASE_PRODUCT)
            values.put("intentType", intent.type().name());
        if (candidate != null) values.put("approvedRequestHash", candidate.requestHash());
        return values;
    }
}
