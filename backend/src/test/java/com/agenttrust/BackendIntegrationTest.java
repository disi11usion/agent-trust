package com.agenttrust;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=ephemeral-test",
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
    @Transactional
    void rejectsCrossTaskParent() {
        UUID parent = addEvent(addTask(), null);
        UUID otherTask = addTask();
        assertThatThrownBy(() -> addEvent(otherTask, parent))
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        cause -> assertThat(cause.getSQLState()).isEqualTo("23503"));
    }

    @Test
    @Transactional
    void rejectsDuplicateEventNumberWithinTask() {
        UUID task = addTask();
        addEvent(task, null);
        assertThatThrownBy(() -> addEvent(task, null)).isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    @Transactional
    void rejectsPaymentAuthorizationWithoutBudget() {
        UUID task = addTask();
        jdbc.sql("""
                INSERT INTO user_intents (task_id, domain_id, version, intent_type, limits)
                VALUES (:task, 'procurement-v1', 1, 'PURCHASE_PRODUCT', CAST(:limits AS jsonb))
                """).param("task", task).param("limits", UNBUDGETED).update();
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO authorizations (task_id, user_id, domain_id, version, intent_version, allowed_actions,
                                            limits, expires_at)
                VALUES (:task, 'buyer', 'procurement-v1', 1, 1, ARRAY['CREATE_ORDER','PAY'], CAST(:limits AS jsonb),
                        now() + interval '1 hour')
                """)
                        .param("task", task)
                        .param("limits", UNBUDGETED)
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "PURCHASE_PRODUCT|{\"productCategory\":\"K\",\"currency\":\"CNY\",\"maxQuantity\":1}",
                "PURCHASE_PRODUCT|{\"productCategory\":\"K\",\"currency\":\"cny\",\"maxQuantity\":\"1\"}",
                "PURCHASE_PRODUCT|{\"productCategory\":\"K\",\"currency\":\"CNY\",\"maxQuantity\":\"01\"}",
                "PURCHASE_PRODUCT|{\"productCategory\":\"K\",\"currency\":\"CNY\",\"maxQuantity\":\"1\",\"x\":\"1\"}",
                "BOOK_MEETING|{\"productCategory\":\"K\",\"currency\":\"CNY\",\"maxQuantity\":\"1\"}"
            })
    @Transactional
    void procurementIntentChecksStillApplyToJsonLimits(String type, String limits) {
        UUID task = addTask();
        assertThatThrownBy(() -> jdbc.sql("""
                        INSERT INTO user_intents (task_id, domain_id, version, intent_type, limits)
                        VALUES (:task, 'procurement-v1', 1, :type, CAST(:limits AS jsonb))
                        """)
                        .param("task", task)
                        .param("type", type)
                        .param("limits", limits)
                        .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @Transactional
    void intentDomainMustMatchItsTask() {
        UUID task = addTask();
        assertThatThrownBy(() -> jdbc.sql("""
                        INSERT INTO user_intents (task_id, domain_id, version, intent_type, limits)
                        VALUES (:task, 'scheduling-v1', 1, 'BOOK_MEETING', '{}')
                        """).param("task", task).update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static final String UNBUDGETED =
            "{\"productCategory\":\"MECHANICAL_KEYBOARD\",\"currency\":\"CNY\",\"maxQuantity\":\"1\"}";

    @ParameterizedTest
    @CsvSource({"ALLOW,48900,A", "ALLOW,48500,A", "ALLOW,48600,B", "DENY,48600,A"})
    @Transactional
    @Sql("/order.sql")
    void ledgerRejectsMismatchOrDeniedDecision(String decision, long amount, String merchant) {
        assertThatThrownBy(() -> insertPayment(decision, amount, merchant))
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class,
                        cause -> assertThat(cause.getSQLState()).isEqualTo("23503"));
    }

    @Test
    @Transactional
    @Sql("/order.sql")
    void ledgerRejectsSecondPaymentEvenWithNewKey() {
        assertThat(insertPayment("ALLOW", 48600, "A")).isOne();
        assertThatThrownBy(() -> insertPayment("ALLOW", 48600, "A")).isInstanceOf(DuplicateKeyException.class);
    }

    private int insertPayment(String decision, long amount, String merchant) {
        return jdbc.sql("""
                INSERT INTO mock_payments (task_id, order_id, decision_id, idempotency_key,
                                           merchant_id, amount_minor, currency)
                SELECT o.task_id, o.id, d.id, gen_random_uuid()::text, :merchant, :amount, 'CNY'
                FROM orders o JOIN policy_decisions d USING (task_id)
                WHERE o.task_id = '00000000-0000-0000-0000-000000000001' AND d.decision = :decision
                """)
                .param("decision", decision)
                .param("merchant", merchant)
                .param("amount", amount)
                .update();
    }

    private UUID addTask() {
        return jdbc.sql("""
                INSERT INTO tasks (user_id, original_request, domain_id)
                VALUES ('buyer', 'Find a keyboard', 'procurement-v1') RETURNING id
                """).query(UUID.class).single();
    }

    private UUID addEvent(UUID task, UUID parent) {
        return jdbc.sql("""
                INSERT INTO execution_events (task_id, event_no, parent_event_id, attempt_id,
                                              agent_id, event_type, action, status)
                VALUES (:task, 1, :parent, gen_random_uuid(), 'runtime', 'TASK_CREATED', 'CREATE', 'SUCCESS')
                RETURNING id
                """)
                .param("task", task)
                .param("parent", parent)
                .query(UUID.class)
                .single();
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
