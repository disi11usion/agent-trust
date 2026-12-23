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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.*;

class IntakeRejectionTest extends IntakeSupport {
    @Test
    void rejectsBeforeParsingAndPreservesConflicts() throws Exception {
        var d = driver();
        var intent = d.planning();
        var forged = PurchaseDriver.sign("Orchestrator", "call-intent", intent);
        var bad = new Envelope("ew==", forged.keyId(), forged.signature());
        reject("calls", Envelope.JSON.writeValueAsBytes(bad), 401, "SIGNATURE");
        reject("calls", PurchaseDriver.wire("Orchestrator", "call-intent", "{".getBytes()), 400, "MALFORMED");
        reject("calls", PurchaseDriver.wire("Orchestrator", "call-ack", intent), 401, "SIGNATURE");
        reject("calls", PurchaseDriver.wire("OrderAgent", "call-intent", intent), 403, "IDENTITY");
        var unpinned = PurchaseDriver.sign("PlannerAgent", "call-intent", intent);
        reject(
                "calls",
                Envelope.JSON.writeValueAsBytes(new Envelope(unpinned.payload(), "0".repeat(64), unpinned.signature())),
                401,
                "SIGNATURE");
        var invalid = d.planning();
        invalid.put("upstream", List.of(UUID.randomUUID()));
        reject("calls", PurchaseDriver.wire("Orchestrator", "call-intent", invalid), 400, "REFERENCE");
        var c = d.register(intent);
        intent.put("parameters", List.of(Map.of("required", "B")));
        reject("calls", PurchaseDriver.wire("Orchestrator", "call-intent", intent), 409, "CONFLICT");
        var result = d.output(c, List.of(), Map.of("sources", "A,B,C"));
        var malformed = d.output(c, List.of(), Map.of("sources", "A" + (char) 0 + "B"));
        reject("results", PurchaseDriver.wire(c.agent(), "agent-result", malformed), 400, "MALFORMED");
        reject("results", PurchaseDriver.wire("Orchestrator", "agent-result", result), 403, "IDENTITY");
        reject("results", PurchaseDriver.wire("PaymentAgent", "agent-result", result), 403, "IDENTITY");
        var other = driver();
        var swapped = other.planning();
        swapped.put("mandate", d.mandate);
        reject("calls", PurchaseDriver.wire("Orchestrator", "call-intent", swapped), 403, "MANDATE");
        result.put("ticketDigest", other.register(other.planning()).digest());
        reject("results", PurchaseDriver.wire("PlannerAgent", "agent-result", result), 403, "TICKET");
        result.put("ticketDigest", c.digest());
        result.put("used", List.of(UUID.randomUUID()));
        reject("results", PurchaseDriver.wire("PlannerAgent", "agent-result", result), 400, "REFERENCE");
        auth.revoke(d.task, 1);
        reject("acks", d.ack(c, new byte[0]), 410, "REVOKED");
        assertThat(events.events(d.task, Long.MAX_VALUE)).hasSize(4);
    }

    @Test
    void replayAndClosure() throws Exception {
        var d = driver();
        var c = d.register(d.planning());
        var raw = PurchaseDriver.wire(c.agent(), "agent-result", d.output(c, List.of(), Map.of("sources", "A,B,C")));
        var first = PurchaseDriver.send("results", raw, 200);
        assertThat(PurchaseDriver.send("results", raw, 200)).isEqualTo(first);
        var changed = PurchaseDriver.wire(c.agent(), "agent-result", d.output(c, List.of(), Map.of("sources", "A")));
        reject("results", changed, 409, "CONFLICT");
        var ack = d.ack(c, raw);
        PurchaseDriver.send("acks", ack, 200);
        PurchaseDriver.send("acks", ack, 200);
        reject("acks", d.ack(c, changed), 409, "CONFLICT");
        var end = d.end();
        PurchaseDriver.send("runs/end", end, 200);
        PurchaseDriver.send("runs/end", end, 200);
        reject("calls", PurchaseDriver.wire("Orchestrator", "call-intent", d.planning()), 409, "ENDED");
        assertThat(events.events(d.task, Long.MAX_VALUE))
                .extracting(e -> e.eventType().name())
                .containsExactly("ROOT", "AUTHORIZE", "DELEGATE", "ACCEPT", "DECISION", "ACK", "RUN_END");
    }

    @Test
    void outOfScopeAndUnavailableMerchantProof() throws Exception {
        var d = driver();
        d.search(false);
        var call = d.register(d.intent("ComparisonAgent", "COMPARE", d.quotes, d.prices));
        var comparison = d.finish(
                call, d.quotes, Map.of("selectedId", d.quotes.getFirst().toString()), false);
        var payment = d.register(d.intent("PaymentAgent", "PAY", List.of(comparison), List.of(PurchaseDriver.ORDER)));
        assertThat(payment.ticket().get("inScope").asBoolean()).isFalse();
        var search = d.register(d.intent(
                "SearchAgent-A", "SEARCH", List.of(d.plan), List.of(Map.of("merchantId", "A", "productId", "KB-1"))));
        var result = d.output(
                search, List.of(d.plan), Map.of("productId", "KB-1", "merchantId", "A", "priceMinor", "45000"));
        result.put("content", Map.of("productId", "KB-1", "merchantId", "A", "priceMinor", "1"));
        reject("results", PurchaseDriver.wire(search.agent(), "agent-result", result), 403, "MERCHANT");
        result.put("merchantReceipt", null);
        reject("results", PurchaseDriver.wire(search.agent(), "agent-result", result), 403, "MERCHANT");
        var failure = d.finish(search, List.of(d.plan), Map.of("error", "TIMEOUT"), false);
        var retry = d.intent(
                "SearchAgent-A", "SEARCH", List.of(d.plan), List.of(Map.of("merchantId", "A", "productId", "KB-1")));
        retry.put("retryOf", failure);
        var next = d.register(retry);
        d.finish(next, List.of(d.plan), Map.of("productId", "KB-1", "merchantId", "A", "priceMinor", "45000"), false);
        retry.put("attemptId", UUID.randomUUID());
        reject("calls", PurchaseDriver.wire("Orchestrator", "call-intent", retry), 400, "REFERENCE");
    }

    @Test
    void noConnectionWhileWaitingForBody() throws Exception {
        var d = driver();
        var body = PurchaseDriver.wire("Orchestrator", "call-intent", d.planning());
        try (var client = new Socket("127.0.0.1", port)) {
            client.setSoTimeout(5000);
            var out = client.getOutputStream();
            out.write(("POST /v1/evidence/calls HTTP/1.1\r\nHost: localhost\r\nContent-Length: " + body.length
                            + "\r\nExpect: 100-continue\r\nConnection: close\r\n\r\n")
                    .getBytes());
            var reader = new java.io.BufferedReader(new java.io.InputStreamReader(client.getInputStream()));
            assertThat(reader.readLine()).contains("100");
            while (!reader.readLine().isEmpty()) {}
            out.write(body, 0, body.length - 1);
            Thread.sleep(100);
            var pool = jdbc.sql("SELECT 1").query(int.class).single();
            assertThat(pool).isOne();
            assertThat(dataSource.getHikariPoolMXBean().getActiveConnections()).isZero();
            out.write(body[body.length - 1]);
            assertThat(reader.readLine()).contains("200");
        }
    }

    @Autowired
    com.zaxxer.hikari.HikariDataSource dataSource;
}
