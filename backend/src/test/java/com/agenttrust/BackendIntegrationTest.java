package com.agenttrust;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@PostgresTest
class BackendIntegrationTest {
    @LocalServerPort
    int port;

    @Test
    void unavailableIsNotAnIntegrityVerdict() throws Exception {
        for (var route : java.util.List.of("db", "anchor")) {
            var response = get("/test/" + route);
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(response.body())
                    .contains(route.equals("db") ? "QUERY_TIMEOUT_UNAVAILABLE" : "ANCHOR_UNAVAILABLE")
                    .doesNotContain("secret", "trusted");
        }
    }

    @Test
    void otherReadFailuresDoNotImplicateTheAnchor() throws Exception {
        var response = get("/test/io");
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).contains("UNAVAILABLE").doesNotContain("ANCHOR", "secret", "trusted");
    }

    @Test
    void unexpectedFailureReturnsSanitizedProblemDetail() throws Exception {
        var response = get("/test/failure");
        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        assertThat(response.body())
                .contains("The request could not be completed.")
                .doesNotContain("internal test detail", "IllegalStateException");
    }

    @Test
    void oldBrowserRoutesAndUnsignedWritesAreClosed() throws Exception {
        assertThat(post("/api/tasks", "{}").statusCode()).isEqualTo(404);
        assertThat(get("/api/tasks").statusCode()).isEqualTo(404);
        assertThat(get("/v1/query/agents").statusCode()).isEqualTo(401);
        assertThat(post("/v1/query/tasks", "{}").statusCode()).isEqualTo(405);
        assertThat(post("/v1/evidence/manifests", "{}").statusCode()).isEqualTo(404);
    }

    private HttpResponse<String> post(String path, String json) throws Exception {
        return send(
                path,
                HttpRequest.newBuilder()
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json)));
    }

    private HttpResponse<String> get(String path) throws Exception {
        return send(path, HttpRequest.newBuilder());
    }

    private HttpResponse<String> send(String path, HttpRequest.Builder builder) throws Exception {
        var request = builder.uri(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(5))
                .build();
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    @RestController
    static class FailureEndpoint {
        @GetMapping("/test/db")
        void db() {
            throw new org.springframework.dao.QueryTimeoutException("secret");
        }

        @GetMapping("/test/anchor")
        void anchor() {
            throw new com.agenttrust.evidence.HistoryAnchors.Unavailable(new java.io.IOException("secret"));
        }

        @GetMapping("/test/io")
        void io() {
            throw new java.io.UncheckedIOException(new java.io.IOException("secret"));
        }

        @GetMapping("/test/failure")
        void fail() {
            throw new IllegalStateException("internal test detail");
        }
    }
}
