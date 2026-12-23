package com.agenttrust.remote;

import static org.assertj.core.api.Assertions.*;

import com.agenttrust.authorization.*;
import com.agenttrust.evidence.*;
import com.agenttrust.procurement.ProcurementDomain;
import com.agenttrust.task.*;
import com.agenttrust.trace.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.*;
import org.springframework.transaction.support.TransactionTemplate;

@org.springframework.context.annotation.Import(com.agenttrust.web.IntakeSocket.class)
@org.springframework.test.context.ActiveProfiles("legacy-test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test"
        })
abstract class IntakeSupport {
    @Autowired
    com.agenttrust.web.IntakeSocket socket;

    static int port;
    static final Map<String, KeyPair> pairs = new HashMap<>();

    @org.junit.jupiter.api.io.TempDir
    static Path directory;

    @DynamicPropertySource
    static void setup(DynamicPropertyRegistry registry) throws Exception {
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = socket.getLocalPort();
        }
        var dir = Files.createTempDirectory(directory, "intake-pins");
        for (var role : List.of(
                "Orchestrator",
                "PlannerAgent",
                "SearchAgent-A",
                "SearchAgent-B",
                "SearchAgent-C",
                "ComparisonAgent",
                "OrderAgent",
                "Merchant",
                "PaymentAgent",
                "Platform")) {
            var pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            pairs.put(role, pair);
            var key = pair.getPublic().getEncoded();
            if (role.equals("Platform")) {
                Files.write(dir.resolve("platform.pub"), key);
                Files.write(dir.resolve("platform.pk8"), pair.getPrivate().getEncoded());
            } else Files.write(Files.createDirectory(dir.resolve(role)).resolve(Canonical.sha256(key) + ".pub"), key);
        }
        registry.add("agenttrust.keys", dir::toString);
        registry.add("agenttrust.search.keys", dir::toString);
        registry.add("agenttrust.evidence.port", () -> port);
    }

    @LocalServerPort
    int web;

    @Autowired
    JdbcClient jdbc;

    void separateListeners() throws Exception {
        assertThat(jdbc.sql("SELECT current_database()").query(String.class).single())
                .isEqualTo("agent_trust_test");
        for (var path : List.of(
                "/v1/evidence",
                "/v1/evidence/calls",
                "/v1/evidence/results",
                "/v1/evidence/acks",
                "/v1/evidence/runs/end")) {
            assertThat(post(web, path, new byte[0]).statusCode()).isBetween(400, 499);
            assertThat(socket.post(path)).startsWith("HTTP/1.1 4");
        }
        assertThatCode(() -> post(port, "/api/tasks", new byte[0])).doesNotThrowAnyException();
        assertThat(post(port, "/api/tasks", new byte[0]).statusCode()).isEqualTo(404);
        assertThat(post(port, "/v1/evidence/calls", new byte[32769]).statusCode())
                .isEqualTo(413);
    }

    static HttpResponse<byte[]> post(int target, String path, byte[] bytes) throws Exception {
        try (var client =
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            return client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + target + path))
                            .timeout(java.time.Duration.ofSeconds(20))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofByteArray(bytes))
                            .build(),
                    HttpResponse.BodyHandlers.ofByteArray());
        }
    }

    @Autowired
    TaskRepository tasks;

    @Autowired
    AuthorizationRepository auth;

    @Autowired
    EvidenceRepository events;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    PlatformKeys keys;

    @Autowired
    ProcurementDomain domain;

    @Autowired
    TraceService traces;

    static final String USER = "evidence-fixture";

    PurchaseDriver driver() throws Exception {
        var g = tx.execute(
                _ -> new ExternalFixture(tasks, auth, domain, events, keys).create(USER, "比较三家商户，购买最低价的同款机械键盘，预算500元"));
        return new PurchaseDriver(g.taskId(), g.id(), System.currentTimeMillis() + 120000);
    }

    TraceReport report(PurchaseDriver d) {
        return traces.review(d.request, USER).report();
    }

    void complete(PurchaseDriver d) {
        var r = report(d);
        assertThat(r.integrity().unverifiedSegments()).isEmpty();
        assertThat(r.missingEvidence()).isEmpty();
        assertThat(r.anomalies()).isEmpty();
        var states = Envelope.JSON.valueToTree(r).get("callStates");
        assertThat(states).isNotNull();
        assertThat(states.size()).isEqualTo(6);
        states.forEach(s -> assertThat(s.asString()).isEqualTo("MATCHED"));
        assertThat(r.evidenceSnapshot())
                .isEqualTo(r.executionTimeline().getLast().historyHash());
        assertThat(r.reconstructionStatus()).isEqualTo(TraceReport.Status.COMPLETE);
        assertThat(r.current().output()).isEqualTo(PurchaseDriver.ORDER);
        var path = r.parameterPaths().get("amountMinor");
        assertThat(path).hasSize(5).containsSubsequence(d.quotes.getFirst(), d.comparison, d.request);
        assertThat(r.parameterLineage())
                .filteredOn(l -> l.field().equals("amountMinor"))
                .allMatch(l -> l.verification() == TraceReport.Verification.VERIFIED)
                .anyMatch(l -> l.sources().stream()
                        .map(TraceReport.Origin::value)
                        .toList()
                        .equals(List.of("45000", "4000", "400")));
        assertThat(r.executionTimeline())
                .filteredOn(e -> e.eventType().name().equals("ACK"))
                .hasSize(6);
        assertThat(jdbc.sql("SELECT count(*) FROM orders WHERE task_id=:id")
                        .param("id", d.task)
                        .query(int.class)
                        .single())
                .isZero();
    }

    void reject(String path, byte[] bytes, int code, String reason) throws Exception {
        PurchaseDriver.send(path, bytes, code);
        assertThat(jdbc.sql("SELECT count(*) FROM evidence_rejections WHERE raw_body=:raw AND reason=:reason")
                        .param("raw", bytes)
                        .param("reason", reason)
                        .query(int.class)
                        .single())
                .isPositive();
    }
}
