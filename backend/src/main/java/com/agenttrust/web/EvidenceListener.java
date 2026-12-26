package com.agenttrust.web;

import com.agenttrust.ledger.*;
import com.sun.net.httpserver.*;
import jakarta.annotation.PreDestroy;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.stereotype.Component;

/** Separate socket and route table, never mounted on the MVC or Unix connector. */
@Component
@Conditional(EvidenceListener.Enabled.class)
final class EvidenceListener {
    static String address(boolean container) {
        return container ? "0.0.0.0" : "127.0.0.1";
    }

    static final class Enabled implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            var env = context.getEnvironment();
            return env.getProperty(
                    "agenttrust.evidence.enabled",
                    Boolean.class,
                    !env.getProperty("agenttrust.verify-only", Boolean.class, false));
        }
    }

    private static final Map<String, String> ROUTES = Map.ofEntries(
            Map.entry("/v1/evidence/declarations", "task-declaration"),
            Map.entry("/v1/evidence/manifests", "agent-manifest"),
            Map.entry("/v1/evidence/conclusions", "conclusion-request"),
            Map.entry("/v1/evidence/executions", "execution-receipt"),
            Map.entry("/v1/evidence/calls", "call-intent"),
            Map.entry("/v1/evidence/results", "agent-result"),
            Map.entry("/v1/evidence/acks", "call-ack"),
            Map.entry("/v1/evidence/runs/end", "run-end"),
            Map.entry("/v1/evidence/delegations", "delegation-request"),
            Map.entry("/v1/evidence/inputs", "input-receipt"),
            Map.entry("/v1/evidence/observations", "context-observation"));
    private final HttpServer server;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore capacity = new Semaphore(64, true);
    private final Semaphore queue = new Semaphore(128);
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1);
    private static final ScopedValue<ReadDeadline> READING = ScopedValue.newInstance();
    private final AgentProtocol protocol;
    private final ClientProtocol clients;

    EvidenceListener(
            AgentProtocol protocol,
            ClientProtocol clients,
            @Value("${agenttrust.evidence.port:19100}") int port,
            @Value("${agenttrust.container.network:false}") boolean container)
            throws IOException {
        this.protocol = protocol;
        this.clients = clients;
        server = HttpServer.create(new InetSocketAddress(address(container), port), 64);
        server.createContext("/", this::handle);
        timer.setRemoveOnCancelPolicy(true);
        // Start the absolute deadline before the JDK server reads headers.
        server.setExecutor(command -> executor.execute(() -> {
            try (var deadline = new ReadDeadline(timer)) {
                ScopedValue.where(READING, deadline).run(command);
            }
        }));
        server.start();
    }

    private boolean admit() {
        if (!queue.tryAcquire()) return false;
        try {
            return capacity.tryAcquire(1500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            queue.release();
        }
    }

    // Interrupt the virtual thread's blocking socket read, never its later database work.
    private static final class ReadDeadline implements AutoCloseable {
        private final Thread reader = Thread.currentThread();
        private final ScheduledFuture<?> timeout;
        private boolean reading = true;

        ReadDeadline(ScheduledExecutorService timer) {
            timeout = timer.schedule(this::expire, 3, TimeUnit.SECONDS);
        }

        private synchronized void expire() {
            if (reading) reader.interrupt();
        }

        @Override
        public synchronized void close() {
            reading = false;
            timeout.cancel(false);
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            var path = exchange.getRequestURI().getRawPath();
            var client = ClientProtocol.ROUTES.get(path);
            var kind = client == null ? ROUTES.get(path) : client;
            if (kind == null) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            if (!exchange.getRequestMethod().equals("POST")) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            if (!admit()) {
                exchange.sendResponseHeaders(429, -1);
                return;
            }
            try {
                byte[] raw = exchange.getRequestBody().readNBytes(32769);
                if (raw.length > 32768) {
                    protocol.reject(kind, raw, 413, "TOO_LARGE");
                    exchange.sendResponseHeaders(413, -1);
                    return;
                }
                READING.get().close();
                if (Thread.currentThread().isInterrupted()) return;
                var reply = client == null ? protocol.receive(kind, raw) : clients.receive(kind, raw);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(reply.status(), reply.body().length);
                exchange.getResponseBody().write(reply.body());
            } catch (RuntimeException unavailable) {
                System.getLogger(getClass().getName())
                        .log(
                                System.Logger.Level.ERROR,
                                "Evidence intake failure: {0}",
                                unavailable.getClass().getName());
                byte[] body = com.agenttrust.contract.Contract.JSON.writeValueAsBytes(
                        java.util.Map.of("reason", com.agenttrust.shared.ApiExceptionHandler.reason(unavailable)));
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(503, body.length);
                exchange.getResponseBody().write(body);
            } finally {
                capacity.release();
            }
        }
    }

    @PreDestroy
    void close() {
        server.stop(0);
        executor.shutdownNow();
        timer.shutdownNow();
    }
}
