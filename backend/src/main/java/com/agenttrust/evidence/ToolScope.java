package com.agenttrust.evidence;

import java.util.*;

/** Domain-owned policy for query parameters, checked before admission and again before dispatch. */
public record ToolScope(
        String action,
        String name,
        String rolePrefix,
        String subject,
        String allowedSubjects,
        Set<String> boundFields) {
    public ToolScope {
        boundFields = Set.copyOf(boundFields);
    }

    public boolean permits(String agent, String operation, Map<String, String> args, Map<String, String> scope) {
        var value = args.get(subject);
        return action.equals(operation)
                && name.equals(args.get("tool"))
                && value != null
                && agent.equals(rolePrefix + value)
                && List.of(scope.getOrDefault(allowedSubjects, "").split(",")).contains(value)
                && boundFields.stream()
                        .allMatch(key -> scope.containsKey(key) && Objects.equals(scope.get(key), args.get(key)));
    }

    public static String digest(String action, Map<String, String> args) {
        var input = new HashMap<>(args);
        for (var key : List.of("caller", "from", "call", "requestDigest")) input.remove(key);
        if ("SEARCH".equals(action) && "remote".equals(input.get("transport"))) {
            if (!input.keySet().equals(Set.of("transport", "planId", "merchantId", "productId", "tool")))
                throw new IllegalArgumentException("Invalid remote parameters");
            String fields = String.join(
                    "\n",
                    "AgentTrust/search-params/v1",
                    action,
                    input.get("tool"),
                    input.get("planId"),
                    input.get("merchantId"),
                    input.get("productId"));
            return Canonical.sha256(fields.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return Canonical.hash("tool-request/v1", action, input);
    }
}
