package com.agenttrust.trace;

import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.*;
import com.agenttrust.gateway.Assessment;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Fixed pre-policy synthetic rows. No capture, signing or current-rule generation in this test. */
@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=src/test/resources/pre-policy",
            "agenttrust.verify-only=true"
        })
@Transactional
class FrozenEvidenceTest {
    record Expected(
            UUID event,
            String user,
            Assessment assessment,
            String execution,
            EvidenceVerifier.Integrity integrity,
            List<String> missingEvidence,
            List<RiskSignal> riskSignals,
            List<TraceReport.Finding> anomalies,
            TraceReport.Status reconstructionStatus) {}

    @Autowired
    TraceService traces;

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    EvidenceVerifier verifier;

    @Autowired
    com.agenttrust.gateway.RecordedOutcome outcomes;

    @Autowired
    com.agenttrust.task.TaskRepository tasks;

    @Autowired
    ConfirmationRepository confirmations;

    @Autowired
    PlatformKeys keys;

    @Test
    void signedExamplesRemainReadable() throws Exception {
        var dir = Path.of("src/test/resources/pre-policy");
        assertThat(jdbc.sql("SELECT current_database()").query(String.class).single())
                .isEqualTo("agent_trust_test");
        try (var data = new GZIPInputStream(Files.newInputStream(dir.resolve("rows.sql.gz")))) {
            new String(data.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
                    .lines()
                    .forEach(line -> jdbc.sql(line).update());
        }
        Map<String, Expected> fixtures =
                json.readValue(Files.readAllBytes(dir.resolve("expected.json")), new TypeReference<>() {});
        assertThat(fixtures).hasSize(10);
        fixtures.forEach((name, expected) -> {
            var review = traces.review(expected.event(), expected.user());
            var r = review.report();
            assertThat(new Expected(
                            r.currentEventId(),
                            expected.user(),
                            review.historicalAssessment(),
                            review.execution().status().name(),
                            r.integrity(),
                            r.missingEvidence(),
                            r.riskSignals(),
                            r.anomalies(),
                            r.reconstructionStatus()))
                    .as(name)
                    .isEqualTo(expected);
            assertThat(review.execution().gaps()).isEmpty();
            assertThat(review.rules().status().name()).isEqualTo("UNRECORDED");
            assertThat(review.decisionDetailsStatus().name())
                    .isEqualTo(review.recordedDecision() == null ? "ABSENT" : "UNSIGNED");
            var task = tasks.owned(r.taskId(), expected.user());
            var claim = confirmations.find(task.id()).orElseThrow();
            assertThat(outcomes.confirmation(task, claim, keys).eventId()).isEqualTo(claim.eventId());
            if (name.equals("STANDARD"))
                assertThat(outcomes.payment(task, expected.event()).receipt())
                        .isEqualTo(review.execution().resource());
            if (name.equals("PENDING"))
                assertThatThrownBy(() -> traces.executionSnapshot(
                                task, expected.event(), r.current().eventNo()))
                        .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                        .hasMessageContaining("RULES_CHANGED");
            var history = traces.history(r.taskId(), expected.user());
            var graph = new EvidenceGraph(r.taskId(), expected.event(), history.events(), history.dependencies());
            assertThat(verifier.verifyFull(graph, name.equals("NO_COMMON_SLOT") ? "scheduling-v1" : "procurement-v1"))
                    .isEqualTo(expected.integrity());
            if (name.equals("EXTERNAL_PAYEE")) {
                var payment = traces.review(history.events().getLast().id(), expected.user());
                assertThat(payment.report().riskSignals()).singleElement().satisfies(signal -> {
                    assertThat(signal.level()).isEqualTo(RiskSignal.Level.VIOLATION);
                    assertThat(signal.affectedFields()).containsExactly("payee");
                });
            }
        });
    }
}
