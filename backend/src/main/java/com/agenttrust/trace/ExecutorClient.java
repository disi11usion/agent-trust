package com.agenttrust.trace;

import static com.agenttrust.contract.Contract.*;

import com.agenttrust.protocol.Envelope;
import java.net.*;
import java.net.http.*;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
final class ExecutorClient implements AutoCloseable {
    record Endpoint(String agentId, String host, int port, String tokenFile) {}

    final List<Endpoint> endpoints;
    final HttpClient client = HttpClient.newBuilder()
            .proxy(HttpClient.Builder.NO_PROXY)
            .connectTimeout(Duration.ofMillis(500))
            .build();

    ExecutorClient(@Value("${agenttrust.executors.file:}") String file) throws Exception {
        endpoints = file.isBlank()
                ? List.of()
                : List.of(Envelope.JSON.readValue(Files.readAllBytes(Path.of(file)), Endpoint[].class));
        var seen = new HashSet<String>();
        for (var e : endpoints)
            require(seen.add(e.agentId)
                    && e.host.matches("[a-zA-Z0-9.-]+")
                    && e.port > 0
                    && e.port <= 65535
                    && Files.isRegularFile(Path.of(e.tokenFile), LinkOption.NOFOLLOW_LINKS));
    }

    byte[] get(Endpoint e, UUID task, UUID nonce) throws Exception {
        require(!TransactionSynchronizationManager.isActualTransactionActive());
        var token = Files.readString(Path.of(e.tokenFile)).strip();
        require(token.matches("[0-9a-f]{64}"));
        var req = HttpRequest.newBuilder(new URI("http", null, e.host, e.port, "/v1/calls/" + task, null, null))
                .GET()
                .timeout(Duration.ofMillis(1500))
                .header("Authorization", "Bearer " + token)
                .header("X-Request-Id", nonce.toString())
                .build();
        // The request timeout stops at the headers. This deadline also covers a body that stalls.
        var pending = client.sendAsync(req, BodyHandlers.limiting(BodyHandlers.ofByteArray(), 1048576));
        try {
            var response = pending.get(2, TimeUnit.SECONDS);
            if (response.statusCode() >= 500) throw new java.io.IOException("Executor unavailable");
            require(response.statusCode() == 200);
            return response.body();
        } finally {
            pending.cancel(true);
        }
    }

    public void close() {
        client.close();
    }
}
