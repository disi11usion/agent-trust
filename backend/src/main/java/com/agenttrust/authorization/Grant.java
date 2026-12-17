package com.agenttrust.authorization;

import java.time.Instant;
import java.util.*;

/** One stored authorization version. Domain limits are copied from the confirmed intent. */
public record Grant(
        UUID id,
        UUID taskId,
        String userId,
        int version,
        int intentVersion,
        String actions,
        Map<String, String> limits,
        int executions,
        Instant confirmed,
        Instant expires,
        Instant revoked) {
    /** Platform fields every AUTHORIZE snapshot carries; a domain adds its own scope fields to these. */
    public Map<String, String> baseSnapshot() {
        return new HashMap<>(Map.of(
                "user", userId,
                "actions", actions,
                "executions", Integer.toString(executions),
                "intentVersion", Integer.toString(intentVersion),
                "confirmed", confirmed.toString(),
                "expires", expires.toString()));
    }
}
