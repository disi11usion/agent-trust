package com.agenttrust.remote;

import static org.assertj.core.api.Assertions.*;

import java.net.*;
import java.net.http.*;
import java.util.*;
import org.junit.jupiter.api.*;

class ExternalFlowTest extends ExternalSupport {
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
    void schedulingIssuesAnExternalMandateWithoutDispatching() throws Exception {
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
                .isEqualTo("external");
        var input = Map.of("version", 1, "inputs", "STANDARD");
        var first = api("/" + id + "/confirm", input, 200);
        assertThat(api("/" + id + "/confirm", input, 200)).isEqualTo(first);
        var signed = PurchaseDriver.verify(
                Base64.getDecoder().decode(first.get("mandate").asString()), "mandate");
        assertThat(signed.get("intakeVersion").asInt()).isEqualTo(59);
        assertThat(signed.get("intentType").asString()).isEqualTo("BOOK_MEETING");
        assertThat(signed.at("/parameters/attendees").asString()).isEqualTo("ann,bob,cai");
        var graph = api("/" + id + "/graph", null, 200);
        assertThat(graph.get("events").size()).isEqualTo(2);
        assertThat(graph.at("/integrity/trusted").asBoolean()).isTrue();
        assertThat(graph.at("/run/state").asString()).isEqualTo("RUNNING");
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
                        "mandateId",
                        permit.get("mandateId").asString(),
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
