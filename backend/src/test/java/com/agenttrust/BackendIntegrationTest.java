package com.agenttrust;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@org.springframework.test.context.ActiveProfiles("legacy-test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=ephemeral-test",
            "agenttrust.evidence.port=0",
            "logging.level.com.agenttrust.shared.ApiExceptionHandler=OFF"
        })
@Import(BackendIntegrationTest.FailureEndpoint.class)
class BackendIntegrationTest {
    @LocalServerPort
    int port;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Flyway flyway;

    @Test
    void validatesMigrationOnDedicatedPostgresDatabase() {
        assertThat(jdbc.sql("SELECT current_database()").query(String.class).single())
                .isEqualTo("agent_trust_test");
        flyway.validate();
        assertThat(jdbc.sql("""
                SELECT success FROM flyway_schema_history WHERE version = :version
                """).param("version", "1").query(Boolean.class).single())
                .isTrue();
        assertThat(jdbc.sql("""
                SELECT tablename FROM pg_tables WHERE schemaname = 'public'
                """).query(String.class).list())
                .contains(
                        "tasks",
                        "user_intents",
                        "authorizations",
                        "delegations",
                        "execution_events",
                        "orders",
                        "policy_decisions",
                        "mock_payments");
    }

    @Test
    void exposesHealthWithoutConnectionDetails() throws Exception {
        var response = get("/actuator/health");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\":\"UP\"").doesNotContain("jdbc:", "components");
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
    void preservesMissingResourceStatus() throws Exception {
        assertThat(get("/test/missing").statusCode()).isEqualTo(404);
    }

    @Test
    void submitRoutesByDomainAndRejectsUnknownOnes() throws Exception {
        var meeting = post("/api/tasks", "{\"originalRequest\":\"为ann,bob预约一个30分钟会议\",\"domain\":\"scheduling-v1\"}");
        assertThat(meeting.statusCode()).isEqualTo(200);
        assertThat(meeting.body()).contains("\"domainId\":\"scheduling-v1\"", "\"BOOK_MEETING\"");
        assertThat(post("/api/tasks", "{\"originalRequest\":\"为ann,bob预约一个30分钟会议\",\"domain\":\"nope\"}")
                        .statusCode())
                .isEqualTo(400);
        // Without a domain the request is read as procurement, which does not accept meeting text.
        assertThat(post("/api/tasks", "{\"originalRequest\":\"为ann,bob预约一个30分钟会议\"}")
                        .statusCode())
                .isEqualTo(400);
    }

    private HttpResponse<String> post(String path, String json) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private HttpResponse<String> get(String path) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(5))
                .build();
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    @RestController
    static class FailureEndpoint {
        @GetMapping("/test/failure")
        void fail() {
            throw new IllegalStateException("internal test detail");
        }
    }
}
