package com.agenttrust.remote;

import com.sun.net.httpserver.*;
import jakarta.annotation.PreDestroy;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Separate socket and route table, never mounted on the MVC or Unix connector. */
@Component
@ConditionalOnProperty(name = "agenttrust.flow", havingValue = "external")
final class EvidenceListener {
    private static final Map<String, String> ROUTES = Map.of(
            "/v1/evidence/calls",
            "call-intent",
            "/v1/evidence/results",
            "agent-result",
            "/v1/evidence/acks",
            "call-ack",
            "/v1/evidence/runs/end",
            "run-end");
    private final HttpServer server;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore capacity = new Semaphore(64);
    private final IntakeService intake;

    EvidenceListener(IntakeService intake, @Value("${agenttrust.evidence.port:19100}") int port) throws IOException {
        this.intake = intake;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 64);
        server.createContext("/", this::handle);
        server.setExecutor(executor);
        server.start();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            var kind = ROUTES.get(exchange.getRequestURI().getRawPath());
            if (kind == null) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            if (!exchange.getRequestMethod().equals("POST")) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            if (!capacity.tryAcquire()) {
                exchange.sendResponseHeaders(429, -1);
                return;
            }
            try {
                byte[] raw = exchange.getRequestBody().readNBytes(32769);
                if (raw.length > 32768) {
                    exchange.sendResponseHeaders(413, -1);
                    return;
                }
                var reply = intake.receive(kind, raw);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(reply.status(), reply.body().length);
                exchange.getResponseBody().write(reply.body());
            } catch (RuntimeException unavailable) {
                System.getLogger(getClass().getName())
                        .log(
                                System.Logger.Level.ERROR,
                                "Evidence intake failure: {0}",
                                unavailable.getClass().getName());
                exchange.sendResponseHeaders(503, -1);
            } finally {
                capacity.release();
            }
        }
    }

    @PreDestroy
    void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
