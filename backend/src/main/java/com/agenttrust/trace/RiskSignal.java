package com.agenttrust.trace;

import java.util.*;

/** An interpretation of verified evidence, never a gateway finding or a signed graph edge. */
public record RiskSignal(
        Code code,
        Level level,
        UUID sourceEventId,
        UUID decisionEventId,
        UUID affectedRequestId,
        String agentId,
        List<UUID> propagationPath,
        List<String> affectedFields) {
    public enum Code {
        UNTRUSTED_INPUT_EXPOSURE,
        UNTRUSTED_DECISION_DEPENDENCY,
        UNTRUSTED_FIELD_SOURCE
    }

    public enum Level {
        EXPOSURE,
        DEPENDENCY,
        VIOLATION
    }
}
