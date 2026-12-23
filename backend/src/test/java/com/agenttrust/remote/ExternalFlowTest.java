package com.agenttrust.remote;

import static com.agenttrust.remote.Envelope.JSON;
import static org.assertj.core.api.Assertions.*;

import java.net.*;
import java.net.http.*;
import java.util.*;
import org.junit.jupiter.api.*;
import tools.jackson.databind.JsonNode;

class ExternalFlowTest extends IntakeSupport {
    private final String token = UUID.randomUUID().toString().replace("-", "").repeat(2);

    JsonNode api(String path, Object body, int expected) throws Exception {
        try (var http = HttpClient.newHttpClient()) {
            var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + web + "/api/tasks" + path))
                    .header("Content-Type", "application/json")
                    .header("Cookie", "agent_trust_owner=" + token);
            if (body != null) req.POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body)));
            var r = http.send(req.build(), HttpResponse.BodyHandlers.ofByteArray());
            assertThat(r.statusCode()).as("%s %s", path, new String(r.body())).isEqualTo(expected);
            return r.body().length == 0 ? null : JSON.readTree(r.body());
        }
    }

    String submit() throws Exception {
        return "/"
                + api("", Map.of("originalRequest", "比较三家商户，购买最低价的同款机械键盘，预算500元"), 200)
                        .get("task")
                        .get("id")
                        .asString();
    }

    @Test
    void confirmationIsStableAndRevocationOnlyAppendsEvidence() throws Exception {
        var path = submit();
        var input = Map.of("version", 1, "inputs", "STANDARD");
        long before = System.currentTimeMillis();
        var first = api(path + "/confirm", input, 200);
        assertThat(api(path + "/confirm", input, 200)).isEqualTo(first);
        var permit = PurchaseDriver.verify(
                Base64.getDecoder().decode(first.get("mandate").asString()), "mandate");
        assertThat(permit.get("expiresAt").asLong()).isBetween(before + 60000, System.currentTimeMillis() + 60000);
        assertThat(permit.get("required").asString()).isEqualTo("A,B,C");
        api(path + "/confirm", Map.of("version", 1, "inputs", "MISSING_B"), 409);
        assertThat(api(path + "/graph", null, 200).get("run").get("state").asString())
                .isEqualTo("RUNNING");
        api(path + "/revoke", Map.of("version", 1), 200);
        var graph = api(path + "/graph", null, 200);
        assertThat(graph.get("run").get("state").asString()).isEqualTo("REVOKED");
        assertThat(graph.get("events").size()).isEqualTo(3);
        assertThat(graph.get("events").get(2).get("eventType").asString()).isEqualTo("REVOKE");
        assertThat(jdbc.sql("SELECT status FROM tasks WHERE id=:id")
                        .param("id", UUID.fromString(path.substring(1)))
                        .query(String.class)
                        .single())
                .isNotEqualTo("CANCELLED");
    }

    @Test
    void schedulingStillUsesInternal() throws Exception {
        var id = api("", Map.of("domain", "scheduling-v1", "originalRequest", "为ann,bob,cai预约一个30分钟会议"), 200)
                .get("task")
                .get("id")
                .asString();
        assertThat(api("/" + id + "/graph", null, 200)
                        .get("events")
                        .get(0)
                        .get("output")
                        .get("flow")
                        .asString())
                .isEqualTo("internal");
        assertThat(api("/" + id + "/confirm", Map.of("version", 1, "inputs", "STANDARD"), 200)
                        .get("assessment")
                        .get("decision")
                        .asString())
                .isEqualTo("ALLOW");
    }

    @Test
    void declaredCompletionDoesNotInventAnOrderProposal() throws Exception {
        var path = submit();
        var first = api(path + "/confirm", Map.of("version", 1, "inputs", "STANDARD"), 200);
        var permit = PurchaseDriver.verify(
                Base64.getDecoder().decode(first.get("mandate").asString()), "mandate");
        var end = PurchaseDriver.wire(
                "Orchestrator",
                "run-end",
                Map.of(
                        "taskId",
                        path.substring(1),
                        "authorizationId",
                        permit.get("authorizationId").asString(),
                        "status",
                        "COMPLETED",
                        "reason",
                        ""));
        PurchaseDriver.send("runs/end", end, 200);
        var run = api(path + "/graph", null, 200).get("run");
        assertThat(run.get("state").asString()).isEqualTo("ENDED");
        assertThat(run.get("gaps").toString()).contains("EXEC_REQ");
    }

    PurchaseDriver peer(JsonNode response) throws Exception {
        String raw = response.get("mandate").asString();
        var m = PurchaseDriver.verify(Base64.getDecoder().decode(raw), "mandate");
        return new PurchaseDriver(
                UUID.fromString(m.get("taskId").asString()),
                UUID.fromString(m.get("authorizationId").asString()),
                m.get("expiresAt").asLong()) {
            @Override
            Map<String, Object> intent(String agent, String action, List<UUID> refs, List<Map<String, String>> args) {
                var i = super.intent(agent, action, refs, args);
                i.put("mandate", raw);
                return i;
            }
        };
    }

    @Test
    void twoGrantsKeepSeparateSignedClosures() throws Exception {
        var path = "/"
                + api("", Map.of("originalRequest", "比较三家商户，同款机械键盘，合理就行"), 200)
                        .get("task")
                        .get("id")
                        .asString();
        var first = peer(api(path + "/confirm", Map.of("version", 1, "inputs", "STANDARD"), 200));
        first.purchase(false, false, false);
        var run = api(path + "/graph", null, 200).get("run");
        assertThat(run.get("assessment").get("decision").asString()).isEqualTo("REQUIRE_APPROVAL");
        var approval = Map.of(
                "version",
                2,
                "eventId",
                first.request,
                "requestHash",
                run.get("requestHash").asString());
        var second = api(path + "/approve", approval, 200);
        assertThat(api(path + "/approve", approval, 200)).isEqualTo(second);
        var d = peer(second);
        reject("calls", PurchaseDriver.wire("Orchestrator", "call-intent", first.planning()), 410, "REVOKED");
        reject("runs/end", first.end(), 410, "REVOKED");
        d.purchase(false, false, false);
        var graph = api(path + "/graph", null, 200);
        assertThat(graph.get("run").get("assessment").get("decision").asString())
                .isEqualTo("ALLOW");
        assertThat(graph.get("run").get("callStates").size()).isEqualTo(6);
        assertThat(events.events(d.task, Long.MAX_VALUE))
                .filteredOn(e -> e.eventType().name().equals("RUN_END"))
                .hasSize(2);
    }

    @Test
    void repeatedPlanWithoutTriggerHasAFinding() throws Exception {
        var path = submit();
        var d = peer(api(path + "/confirm", Map.of("version", 1, "inputs", "STANDARD"), 200));
        d.finish(d.register(d.planning()), List.of(), Map.of("sources", "A,B,C"), false);
        d.purchase(false, false, false);
        var run = api(path + "/graph", null, 200).get("run");
        assertThat(run.get("gaps").toString()).contains("UNEXPLAINED_REPLAN");
        assertThat(run.get("assessment").get("decision").asString()).isEqualTo("DENY");
    }

    @Test
    void secondRegistrationIsUnexplainedEvenIfTheFirstIsStillPending() throws Exception {
        var path = submit();
        var d = peer(api(path + "/confirm", Map.of("version", 1, "inputs", "STANDARD"), 200));
        d.register(d.planning());
        d.register(d.planning());
        var run = api(path + "/graph", null, 200).get("run");
        assertThat(run.get("gaps").toString()).contains("UNEXPLAINED_REPLAN");
    }

    @Test
    void priorGrantsCannotSupplyInputsToANewGrant() throws Exception {
        var path = "/"
                + api("", Map.of("originalRequest", "比较三家商户，同款机械键盘，合理就行"), 200)
                        .get("task")
                        .get("id")
                        .asString();
        var first = peer(api(path + "/confirm", Map.of("version", 1, "inputs", "STANDARD"), 200));
        first.purchase(false, false, false);
        var run = api(path + "/graph", null, 200).get("run");
        api(path + "/approve", Map.of("version", 2, "eventId", first.request, "requestHash", "0".repeat(64)), 409);
        var second = peer(api(
                path + "/approve",
                Map.of(
                        "version",
                        2,
                        "eventId",
                        first.request,
                        "requestHash",
                        run.get("requestHash").asString()),
                200));
        var invalid = second.intent(
                "SearchAgent-A",
                "SEARCH",
                List.of(first.plan),
                List.of(Map.of("productId", "KB-1", "merchantId", "A")));
        reject("calls", PurchaseDriver.wire("Orchestrator", "call-intent", invalid), 400, "REFERENCE");
        reject("acks", first.ack(first.order, new byte[0]), 410, "REVOKED");
        var old = first.output(first.order, List.of(first.comparison), PurchaseDriver.ORDER);
        reject("results", PurchaseDriver.wire("OrderAgent", "agent-result", old), 410, "REVOKED");
        var graph = api(path + "/graph", null, 200);
        assertThat(graph.get("run").get("callStates").size()).isZero();
        assertThat(graph.get("run").get("version").asInt()).isEqualTo(2);
    }
}
