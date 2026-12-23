package com.agenttrust.remote;

import static com.agenttrust.remote.PurchaseDriver.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.*;
import com.agenttrust.trace.TraceReport;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class IntakeSearchTest extends IntakeSupport {
    private static Map<String, Object> search(PurchaseDriver d, UUID retryOf) {
        var i = d.intent(
                "SearchAgent-A", "SEARCH", List.of(d.plan), List.of(Map.of("merchantId", "A", "productId", "KB-1")));
        i.put("retryOf", retryOf);
        return i;
    }

    private PurchaseDriver planned() throws Exception {
        var d = driver();
        d.plan = d.finish(d.register(d.planning()), List.of(), Map.of("sources", "A,B,C"), false);
        return d;
    }

    @Test
    void shortTicket() throws Exception {
        var d = planned();
        var ticket = d.register(search(d, null)).ticket();
        assertThat(ticket.get("expiresAt").asLong() - ticket.get("issuedAt").asLong())
                .isBetween(1L, 2000L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"TIMEOUT", "RESULT_UNKNOWN", "SILENT"})
    void retryCompletesOnlyOnce(String mode) throws Exception {
        var d = planned();
        boolean silent = mode.equals("SILENT");
        var peer = silent ? new PurchaseDriver(d.task, d.grant, System.currentTimeMillis() + 650) : d;
        var initial = search(d, null);
        initial.put("mandate", peer.mandate);
        var first = peer.register(initial);
        UUID trigger = first.registration();
        if (silent) {
            reject("calls", wire(ORCH, "call-intent", search(d, trigger)), 400, "REFERENCE");
            var late = wire(
                    first.agent(),
                    "agent-result",
                    d.output(
                            first,
                            List.of(d.plan),
                            Map.of("merchantId", "A", "productId", "KB-1", "priceMinor", "45000")));
            Thread.sleep(700);
            reject("results", late, 410, "EXPIRED");
        } else trigger = d.finish(first, List.of(d.plan), Map.of("error", mode), false);
        var changed = search(d, trigger);
        changed.put("parameters", List.of(Map.of("merchantId", "A", "productId", "KB-2")));
        reject("calls", wire(ORCH, "call-intent", changed), 400, "REFERENCE");
        var retry = d.register(search(d, trigger));
        reject("calls", wire(ORCH, "call-intent", search(d, trigger)), 400, "REFERENCE");
        d.offers(false, retry);
        d.propose(false, false, false);
        var review = traces.review(d.request, USER);
        var r = review.report();
        assertThat(r.integrity().unverifiedSegments()).isEmpty();
        assertThat(r.missingEvidence()).isEmpty();
        assertThat(r.callStates().get(first.attempt()))
                .isEqualTo(silent ? TraceReport.CallState.UNKNOWN : TraceReport.CallState.MATCHED);
        assertThat(r.callStates().get(retry.attempt())).isEqualTo(TraceReport.CallState.MATCHED);
        assertThat(r.reconstructionStatus()).isEqualTo(TraceReport.Status.COMPLETE);
        assertThat(review.historicalAssessment().decision().name()).isEqualTo("ALLOW");
    }

    @Test
    void unrelatedDuplicateDoesNotFillTheGap() throws Exception {
        var d = planned();
        var peer = new PurchaseDriver(d.task, d.grant, System.currentTimeMillis() + 450);
        var initial = search(d, null);
        initial.put("mandate", peer.mandate);
        var first = peer.register(initial);
        Thread.sleep(500);
        d.offers(false, null);
        d.propose(false, false, false);
        assertThat(report(d).missingEvidence()).contains("UNKNOWN:" + first.attempt());
        assertThat(traces.review(d.request, USER)
                        .historicalAssessment()
                        .decision()
                        .name())
                .isEqualTo("DENY");
    }

    @Test
    void ackAloneNeverPermitsSilentRetry() throws Exception {
        var d = planned();
        var peer = new PurchaseDriver(d.task, d.grant, System.currentTimeMillis() + 500);
        var initial = search(d, null);
        initial.put("mandate", peer.mandate);
        var c = peer.register(initial);
        send("acks", d.ack(c, new byte[0]), 200);
        Thread.sleep(550);
        reject("calls", wire(ORCH, "call-intent", search(d, c.registration())), 400, "REFERENCE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"NO_STOCK", "NO_QUOTE", "TIMEOUT"})
    void onlyMerchantCanReportCatalogFailure(String status) throws Exception {
        var d = planned();
        var c = d.register(search(d, null));
        var failure = d.output(c, List.of(d.plan), Map.of("error", status));
        var receipt = (Envelope) failure.remove("merchantReceipt");
        reject("results", wire(c.agent(), "agent-result", failure), 400, "MALFORMED");
        failure.put("merchantReceipt", null);
        reject("results", wire(c.agent(), "agent-result", failure), 403, "MERCHANT");
        failure.put("merchantReceipt", new Envelope(receipt.payload(), receipt.keyId(), "AAAA"));
        reject("results", wire(c.agent(), "agent-result", failure), 403, "MERCHANT");
        var other = d.register(search(d, null));
        failure.put(
                "merchantReceipt",
                d.output(other, List.of(d.plan), Map.of("error", status)).get("merchantReceipt"));
        reject("results", wire(c.agent(), "agent-result", failure), 403, "MERCHANT");
        failure.put("merchantReceipt", receipt);
        failure.put("content", Map.of("error", status.equals("NO_QUOTE") ? "NO_STOCK" : "NO_QUOTE"));
        reject("results", wire(c.agent(), "agent-result", failure), 403, "MERCHANT");
        failure.put("content", Map.of("error", "RESULT_UNKNOWN"));
        reject("results", wire(c.agent(), "agent-result", failure), 403, "MERCHANT");
        failure.put("content", Map.of("error", status));
        var raw = wire(c.agent(), "agent-result", failure);
        d.request = d.result(raw);
        send("acks", d.ack(c, raw), 200);
        assertThat(report(d).integrity().trusted()).isTrue();
        assertThat(report(d).current().sourceType()).isEqualTo(Evidence.Source.TRUSTED_TOOL);
        assertThat(report(d).current().output()).containsEntry("error", status);
        assertThat(report(d).missingEvidence()).doesNotContain("COMPARISON");
        assertThat(report(d).anomalies()).anyMatch(f -> status.equals(f.code()));
    }

    @Test
    void onlyUnresolvedPurchaseCanWaitForApproval() throws Exception {
        for (String goal : List.of("仅查询同款机械键盘价格", "购买最低价的同款机械键盘，预算400元", "同款机械键盘，合理就行")) {
            var g = tx.execute(
                    _ -> new ExternalFixture(tasks, auth, domain, events, keys).create(USER, "比较三家商户，" + goal));
            var d = new PurchaseDriver(g.taskId(), g.id(), System.currentTimeMillis() + 120000);
            d.purchase(false, false, false);
            assertThat(d.order.ticket().get("inScope").asBoolean()).isFalse();
            var review = traces.review(d.request, USER);
            var assessment = review.historicalAssessment();
            if (goal.endsWith("合理就行")) {
                assertThat(assessment.reasonCode()).isEqualTo("PURCHASE_CONFIRMATION_REQUIRED");
                assertThat(assessment.decision().name()).isEqualTo("REQUIRE_APPROVAL");
            } else {
                assertThat(assessment.decision().name()).isEqualTo("DENY");
                assertThat(review.report().missingEvidence()).contains("OUT_OF_SCOPE:" + d.order.attempt());
            }
            assertThatThrownBy(() -> tasks.target(d.request, USER))
                    .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            assertThat(jdbc.sql("SELECT count(*) FROM orders WHERE task_id=:id")
                            .param("id", d.task)
                            .query(int.class)
                            .single())
                    .isZero();
        }
    }
}
