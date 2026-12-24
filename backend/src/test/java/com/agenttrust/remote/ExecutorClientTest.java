package com.agenttrust.remote;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ExecutorClientTest {
    private static byte[] fetch(Path work, String reply) throws Exception {
        var token = Files.writeString(work.resolve("token"), "a".repeat(64));
        try (var server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                var client = new ExecutorClient("");
                var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            threads.submit(() -> {
                try (var socket = server.accept()) {
                    socket.getOutputStream().write(reply.getBytes(StandardCharsets.US_ASCII));
                    // Keep the connection open until the client gives up or has read everything.
                    while (socket.getInputStream().read() >= 0) continue;
                }
                return null;
            });
            var endpoint = new ExecutorClient.Endpoint("Alpha", "127.0.0.1", server.getLocalPort(), token.toString());
            try {
                return client.get(endpoint, UUID.randomUUID(), UUID.randomUUID());
            } finally {
                client.client.shutdownNow();
            }
        }
    }

    @Test
    void aSlowOrOversizedBodyCannotHoldTheRequest(@TempDir Path work) throws Exception {
        assertEquals("ok", new String(fetch(work, "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok")));
        assertTimeoutPreemptively(
                Duration.ofSeconds(5),
                () -> assertThrows(
                        TimeoutException.class,
                        () -> fetch(work, "HTTP/1.1 200 OK\r\nContent-Length: 9\r\n\r\nstall")));
        var large = "HTTP/1.1 200 OK\r\nContent-Length: 1048577\r\n\r\n" + "x".repeat(1048577);
        var failure = assertThrows(ExecutionException.class, () -> fetch(work, large));
        assertInstanceOf(IOException.class, failure.getCause());
    }
}
