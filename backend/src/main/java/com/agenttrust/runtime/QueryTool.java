package com.agenttrust.runtime;

import com.agenttrust.evidence.AgentTraceContext;
import java.util.Map;

/** Immutable query in, untrusted value out. No writer or transaction crosses this interface. */
@FunctionalInterface
public interface QueryTool<Q extends QueryTool.Input, R> {
    R invoke(Q query);

    final class TimedOut extends RuntimeException {}

    interface Input {
        AgentTraceContext context();

        String tool();

        Map<String, String> arguments();
    }
}
