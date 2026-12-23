package com.agenttrust.remote;

import static com.agenttrust.contract.Contract.*;
import static com.agenttrust.remote.Registry.*;
import static com.agenttrust.remote.Wire.*;

import com.agenttrust.contract.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.time.Duration;
import java.util.*;
import java.util.function.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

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
        require(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
        var token = Files.readString(Path.of(e.tokenFile)).strip();
        require(token.matches("[0-9a-f]{64}"));
        var req = HttpRequest.newBuilder(new URI("http", null, e.host, e.port, "/v1/calls/" + task, null, null))
                .GET()
                .timeout(Duration.ofMillis(1500))
                .header("Authorization", "Bearer " + token)
                .header("X-Request-Id", nonce.toString())
                .build();
        var response = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
        try (var stream = response.body()) {
            require(response.statusCode() == 200);
            return stream.readNBytes(1048577);
        }
    }

    public void close() {
        client.close();
    }
}
