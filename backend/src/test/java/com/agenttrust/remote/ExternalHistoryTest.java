package com.agenttrust.remote;

import static com.agenttrust.remote.PurchaseDriver.*;
import static org.assertj.core.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ExternalHistoryTest extends ExternalSupport {
    PurchaseDriver begin(String suffix) throws Exception {
        String path = "/"
                + api("", Map.of("originalRequest", "比较三家商户，" + suffix), 200)
                        .get("task")
                        .get("id")
                        .asString();
        return peer(api(path + "/confirm", Map.of("version", 1, "inputs", "STANDARD"), 200));
    }

    PurchaseDriver query() throws Exception {
        return begin("仅查询同款机械键盘价格");
    }

    Map<String, Object> search(PurchaseDriver d) {
        return d.intent(
                "SearchAgent-A", "SEARCH", List.of(d.plan), List.of(Map.of("merchantId", "A", "productId", "KB-1")));
    }

    UUID compare(PurchaseDriver d) throws Exception {
        var call = d.register(d.intent("ComparisonAgent", "COMPARE", d.quotes, d.prices));
        return d.finish(call, d.quotes, Map.of("selectedId", d.quotes.getFirst().toString()), false);
    }

    JsonNode completeQuery(PurchaseDriver d) throws Exception {
        compare(d);
        send("runs/end", d.end(), 200);
        var run = api("/" + d.task + "/graph", null, 200).get("run");
        assertThat(run.get("state").asString()).isEqualTo("ENDED");
        assertThat(run.path("assessment").isNull() || run.path("assessment").isMissingNode())
                .isTrue();
        assertThat(run.path("requestId").isNull() || run.path("requestId").isMissingNode())
                .isTrue();
        assertThat(run.get("gaps").toString()).doesNotContain("EXEC_REQ");
        return run;
    }

    @Test
    void queryMustActuallyCollectTheRequiredQuotes() throws Exception {
        var d = query();
        d.plan = d.finish(d.register(d.planning()), List.of(), Map.of("sources", "A,B,C"), false);
        var a = d.finish(
                d.register(search(d)),
                List.of(d.plan),
                Map.of("merchantId", "A", "productId", "KB-1", "priceMinor", "45000"),
                false);
        d.quotes.add(a);
        d.prices.add(Map.of("merchantId", "A", "id", a.toString(), "amountMinor", "48600"));
        assertThat(completeQuery(d).get("gaps").toString())
                .contains("QUOTE:B", "QUOTE:C")
                .doesNotContain("QUOTE:A");
    }

    @Test
    void queryCannotHideAnUnusedQuoteBehindAnEarlierCompleteComparison() throws Exception {
        var d = query();
        d.search(false);
        compare(d);
        d.quotes.remove(1);
        d.prices.remove(1);
        assertThat(completeQuery(d).get("gaps").toString()).contains("DECISION_INPUT:B", "OMITTED_QUOTE");
    }

    @Test
    void queryConsumesVerifiedRetryWithoutLosingTheOriginalUnknown() throws Exception {
        var d = query();
        d.plan = d.finish(d.register(d.planning()), List.of(), Map.of("sources", "A,B,C"), false);
        var first = d.register(search(d));
        var retry = search(d);
        retry.put("retryOf", first.registration());
        Thread.sleep(Math.max(0, first.ticket().get("expiresAt").asLong() - System.currentTimeMillis() + 10));
        d.offers(false, d.register(retry));
        var run = completeQuery(d);
        assertThat(run.get("callStates").get(first.attempt().toString()).asString())
                .isEqualTo("UNKNOWN");
        assertThat(run.get("gaps").size()).isZero();
    }

    @Test
    void matchingAckAfterRunEndUnlocksOnlyTheVerifiedApproval() throws Exception {
        var d = begin("同款机械键盘，合理就行");
        d.search(false);
        var comparison = compare(d);
        var order = d.register(d.intent("OrderAgent", "CREATE_ORDER", List.of(comparison), List.of(ORDER)));
        var raw = wire(order.agent(), "agent-result", d.output(order, List.of(comparison), ORDER));
        var request = d.result(raw);
        send("runs/end", d.end(), 200);
        String path = "/" + d.task;
        var run = api(path + "/graph", null, 200).get("run");
        var approval = Map.of(
                "version",
                2,
                "eventId",
                request,
                "requestHash",
                run.get("requestHash").asString());
        api(path + "/approve", approval, 409);
        send("acks", d.ack(order, raw), 200);
        var accepted = api(path + "/approve", approval, 200);
        assertThat(api(path + "/approve", approval, 200)).isEqualTo(accepted);
        assertThat(accepted.get("version").asInt()).isEqualTo(2);
    }

    @Test
    void historyHintsAtExternalFlowWithoutChangingTaskStatus() throws Exception {
        var d = query();
        var summary = api("", null, 200).get(0);
        assertThat(summary.get("id").asString()).isEqualTo(d.task.toString());
        assertThat(summary.get("status").asString()).isEqualTo("AUTHORIZED");
        assertThat(summary.path("external").asBoolean(false)).isTrue();
        api("", Map.of("domain", "scheduling-v1", "originalRequest", "为ann,bob,cai预约一个30分钟会议"), 200);
        var meeting = api("", null, 200).get(0);
        assertThat(meeting.get("domainId").asString()).isEqualTo("scheduling-v1");
        assertThat(meeting.get("external").asBoolean()).isTrue();
        assertThat(meeting.get("status").asString()).isEqualTo("PENDING_CONFIRMATION");
    }
}
