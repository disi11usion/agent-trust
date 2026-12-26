package com.agenttrust.evidence;

import java.util.*;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;

/** Opt-in local benchmark. Aggregate durations only, never identifiers, SQL values or evidence. */
public final class TraceTiming {
    private static final ScopedValue<Map<String, Long>> TIMES = ScopedValue.newInstance();
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(TraceTiming.class);

    private TraceTiming() {}

    public static <T> T trace(Supplier<T> work) {
        if (!LOG.isDebugEnabled()) return work.get();
        var times = new TreeMap<String, Long>();
        T result = ScopedValue.where(TIMES, times).call(() -> measure("total", work));
        LOG.debug("Trace nanos {}", times);
        return result;
    }

    public static <T> T measure(String stage, Supplier<T> work) {
        if (!TIMES.isBound()) return work.get();
        long start = System.nanoTime();
        var result = work.get();
        TIMES.get().merge(stage, System.nanoTime() - start, Long::sum);
        return result;
    }
}
