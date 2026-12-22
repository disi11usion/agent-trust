package com.agenttrust.shared;

import io.opentelemetry.api.trace.*;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import java.util.Collection;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public final class Telemetry implements AutoCloseable {
    public static final String WORKFLOW = "invoke_workflow procurement";
    public static final String SEARCH = "execute_tool catalog_search";
    private final SdkTracerProvider provider;
    private final Tracer tracer;

    @Autowired
    public Telemetry(
            @Value("${agenttrust.telemetry.enabled:false}") boolean enabled,
            @Value("${agenttrust.telemetry.sample-rate:1}") double rate) {
        this(enabled, rate, new LocalExporter());
    }

    public Telemetry(boolean enabled, double rate, SpanExporter exporter) {
        provider = enabled
                ? SdkTracerProvider.builder()
                        .setSampler(Sampler.parentBased(Sampler.traceIdRatioBased(rate)))
                        .addSpanProcessor(BatchSpanProcessor.builder(exporter)
                                .setMaxQueueSize(1024)
                                .build())
                        .build()
                : null;
        tracer = enabled ? provider.get("com.agenttrust.procurement") : null;
    }

    public <T> T observe(String name, Supplier<T> operation) {
        return observe(name, null, operation);
    }

    private <T> T observe(String name, String tool, Supplier<T> operation) {
        if (tracer == null) return operation.get();
        Span span;
        try {
            var builder =
                    tracer.spanBuilder(name).setSpanKind(SpanKind.INTERNAL).setAttribute("agenttrust.mock", true);
            if (name.equals(WORKFLOW))
                builder.setAttribute("gen_ai.operation.name", "invoke_workflow")
                        .setAttribute("gen_ai.agent.name", "procurement")
                        .setAttribute("gen_ai.agent.invocation.root", true);
            if (tool != null)
                builder.setAttribute("gen_ai.operation.name", "execute_tool").setAttribute("gen_ai.tool.name", tool);
            span = builder.startSpan();
        } catch (RuntimeException unavailable) {
            return operation.get();
        }
        // Never retry a business operation if scope restoration or export fails.
        try {
            return scoped(span::makeCurrent, operation);
        } catch (RuntimeException failure) {
            if (!(failure instanceof ResponseStatusException response
                    && response.getStatusCode().is4xxClientError()))
                quietly(() -> span.setAttribute("error.type", failure.getClass().getName())
                        .setStatus(StatusCode.ERROR));
            throw failure;
        } finally {
            quietly(span::end);
        }
    }

    public <T> Callable<T> tool(String tool, Supplier<T> lookup) {
        if (tracer == null) return lookup::get;
        Context parent;
        try {
            parent = Context.current();
        } catch (RuntimeException unavailable) {
            return lookup::get;
        }
        return () -> scoped(parent::makeCurrent, () -> observe(SEARCH, tool, lookup));
    }

    public static <T> T scoped(Supplier<Scope> open, Supplier<T> operation) {
        Scope scope;
        try {
            scope = open.get();
        } catch (RuntimeException unavailable) {
            return operation.get();
        }
        try {
            return operation.get();
        } finally {
            quietly(scope::close);
        }
    }

    private static void quietly(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException ignored) {
            /* Diagnostics are best effort. */
        }
    }

    public CompletableResultCode flush() {
        return provider == null ? CompletableResultCode.ofSuccess() : provider.forceFlush();
    }

    public void close() {
        if (provider != null) provider.close();
    }

    private static final class LocalExporter implements SpanExporter {
        public CompletableResultCode export(Collection<SpanData> spans) {
            for (var span : spans)
                LoggerFactory.getLogger(Telemetry.class)
                        .info(
                                "span={} durationUs={}",
                                span.getName(),
                                (span.getEndEpochNanos() - span.getStartEpochNanos()) / 1000);
            return CompletableResultCode.ofSuccess();
        }

        public CompletableResultCode flush() {
            return CompletableResultCode.ofSuccess();
        }

        public CompletableResultCode shutdown() {
            return CompletableResultCode.ofSuccess();
        }
    }
}
