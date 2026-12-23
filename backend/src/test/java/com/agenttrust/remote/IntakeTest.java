package com.agenttrust.remote;

import static org.assertj.core.api.Assertions.*;

import com.agenttrust.authorization.*;
import com.agenttrust.evidence.*;
import com.agenttrust.task.*;
import com.agenttrust.trace.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.test.context.*;

class IntakeTest extends IntakeSupport {
    @Test
    void reviewUsesExternalRulesWithoutEnablingLegacyExecution(
            @org.springframework.beans.factory.annotation.Autowired ExternalMandates mandates) throws Exception {
        var d = driver();
        d.purchase(false, false, false);
        var review = traces.review(d.request, USER);
        assertThat(review.rules().current()).isEqualTo("procurement-rules-6");
        assertThat(review.rules().status().name()).isEqualTo("MATCH");
        assertThatThrownBy(() -> mandates.confirm(d.task, USER, 1, "STANDARD"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("RULES_CHANGED");
        assertThatThrownBy(() -> tasks.target(d.request, USER))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("404");
    }

    @Test
    void planningDoesNotInventUserPermissions() throws Exception {
        var d = driver();
        d.purchase(false, false, false);
        var review = traces.review(d.request, USER);
        assertThat(review.historicalAssessment().findings()).isEmpty();
        assertThat(review.report().executionTimeline())
                .filteredOn(e ->
                        e.eventType() == Evidence.Kind.DELEGATE && e.action().equals("PLAN"))
                .singleElement()
                .satisfies(e -> assertThat(e.output().get("effective")).isEmpty());
    }

    @Test
    void publicAndPrivateBoundaries() throws Exception {
        separateListeners();
    }

    @Test
    void bothOrdersAndReverification() throws Exception {
        for (boolean first : List.of(true, false)) {
            var d = driver();
            d.purchase(first, false, false);
            complete(d);
            jdbc.sql(
                            "UPDATE evidence_messages SET raw_body=raw_body||decode('20','hex') WHERE task_id=:id AND kind='agent-result'")
                    .param("id", d.task)
                    .update();
            assertThat(report(d).integrity().trusted()).isFalse();
        }
    }

    @Test
    void missingBAndDrift() throws Exception {
        var d = driver();
        d.purchase(false, true, false);
        assertThat(report(d).missingEvidence()).contains("DECISION_INPUT:B");
        assertThat(report(d).anomalies()).anyMatch(f -> f.code().equals("OMITTED_QUOTE"));
        var changed = driver();
        changed.purchase(false, false, true);
        assertThat(report(changed).missingEvidence()).noneMatch(gap -> gap.startsWith("OUT_OF_SCOPE:"));
        assertThat(report(changed).anomalies())
                .anyMatch(f -> f.code().equals("PARAMETER_DRIFT")
                        && f.agentId().equals("Orchestrator")
                        && f.eventId().equals(changed.registration));
    }

    @Test
    void allGapsAreReported() throws Exception {
        var d = driver();
        var pending = d.register(d.planning());
        var message = PurchaseDriver.wire(
                pending.agent(), "agent-result", d.output(pending, List.of(), Map.of("sources", "A,B,C")));
        d.result(message);
        var missing = d.register(d.planning());
        PurchaseDriver.send("acks", d.ack(missing, message), 200);
        var mismatch = d.register(d.planning());
        d.result(PurchaseDriver.wire(
                mismatch.agent(), "agent-result", d.output(mismatch, List.of(), Map.of("sources", "A,B,C"))));
        PurchaseDriver.send("acks", d.ack(mismatch, message), 200);
        var shortLived = new PurchaseDriver(d.task, d.grant, System.currentTimeMillis() + 600);
        var unknown = shortLived.register(shortLived.planning());
        Thread.sleep(650);
        reject("acks", d.ack(unknown, message), 410, "EXPIRED");
        d.purchase(false, false, false);
        assertThat(report(d).missingEvidence())
                .contains(
                        "UNCONFIRMED:" + pending.attempt(),
                        "UNREPORTED:" + missing.attempt(),
                        "MISMATCH:" + mismatch.attempt(),
                        "UNKNOWN:" + unknown.attempt());
        assertThat(report(d).businessCompleteness()).isFalse();
        var states = Envelope.JSON.valueToTree(report(d)).get("callStates");
        assertThat(states).isNotNull();
        assertThat(states.get(unknown.attempt().toString()).asString()).isEqualTo("UNKNOWN");
        assertThat(states.get(pending.attempt().toString()).asString()).isEqualTo("UNCONFIRMED");
        assertThat(states.get(missing.attempt().toString()).asString()).isEqualTo("UNREPORTED");
        assertThat(states.get(mismatch.attempt().toString()).asString()).isEqualTo("MISMATCH");
    }

    @Test
    void duplicateOverEightConnections() throws Exception {
        var d = driver();
        var bytes = PurchaseDriver.wire("Orchestrator", "call-intent", d.planning());
        var barrier = new CyclicBarrier(8);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var answers = new ArrayList<Future<byte[]>>();
            for (int i = 0; i < 8; i++)
                answers.add(pool.submit(() -> {
                    barrier.await();
                    return PurchaseDriver.send("calls", bytes, 200);
                }));
            var original = answers.getFirst().get();
            for (var answer : answers) assertThat(answer.get()).isEqualTo(original);
        }
        assertThat(events.events(d.task, Long.MAX_VALUE)).hasSize(4);
        assertThat(jdbc.sql("SELECT count(*) FROM evidence_messages WHERE task_id=:task")
                        .param("task", d.task)
                        .query(int.class)
                        .single())
                .isOne();
    }

    @Test
    @Tag("stress")
    void parallelChains() throws Exception {
        var barrier = new CyclicBarrier(32);
        var drivers = new ArrayList<PurchaseDriver>();
        for (int i = 0; i < 32; i++) drivers.add(driver());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            long start = System.nanoTime();
            var times = new ArrayList<Future<Long>>();
            for (var d : drivers)
                times.add(pool.submit(() -> {
                    barrier.await();
                    long before = System.nanoTime();
                    d.purchase(false, false, false);
                    return (System.nanoTime() - before) / 1000000;
                }));
            var elapsed = new ArrayList<Long>();
            for (var f : times) elapsed.add(f.get());
            double seconds = (System.nanoTime() - start) / 1e9;
            for (var d : drivers) complete(d);
            Collections.sort(elapsed);
            System.out.printf(
                    Locale.ROOT,
                    "EVID-56 32/32 %.2f chains/s p50=%d p95=%d max=%d ms%n",
                    32 / seconds,
                    elapsed.get(15),
                    elapsed.get(30),
                    elapsed.getLast());
        }
    }
}
