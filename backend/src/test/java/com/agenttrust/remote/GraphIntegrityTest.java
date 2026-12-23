package com.agenttrust.remote;

import static org.assertj.core.api.Assertions.*;

import java.net.URI;
import java.net.http.*;
import java.util.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class GraphIntegrityTest extends ExternalSupport {
    @org.junit.jupiter.api.Test
    void invalidAuthorizationShapeDoesNotHideStoredEvidence() throws Exception {
        var path = submit();
        var d = peer(api(path + "/confirm", Map.of("version", 1, "inputs", "STANDARD"), 200));
        jdbc.sql("""
            UPDATE execution_events SET input_summary=jsonb_set(input_summary,'{mandateExpires}','false'::jsonb)
            WHERE task_id=:task AND event_type='AUTHORIZE'
            """).param("task", d.task).update();
        var before = versions(d.task);
        var graph = api(path + "/graph", null, 200);
        assertThat(graph.at("/integrity/trusted").asBoolean(true)).isFalse();
        assertThat(graph.at("/integrity/unverifiedSegments").toString()).contains("MALFORMED_EVIDENCE");
        assertThat(graph.get("events").size()).isEqualTo(2);
        assertThat(graph.at("/events/1/input/mandateExpires").isBoolean()).isTrue();
        assertThat(graph.get("dependencies").size()).isOne();
        assertThat(graph.hasNonNull("run")).isFalse();
        assertThat(versions(d.task)).isEqualTo(before);
    }

    @ParameterizedTest
    @CsvSource({"EVENT,HASH:", "MESSAGE,INTAKE_MESSAGE:", "MANDATE,MANDATE_PROOF:", "AUTH,HASH:", "ROOT,HASH:"})
    void damagedGraphIsVisibleOnlyToOwnerAndNeverGrantsApproval(String damage, String issue) throws Exception {
        String path = "/"
                + api("", Map.of("originalRequest", "比较三家商户，同款机械键盘，合理就行"), 200)
                        .get("task")
                        .get("id")
                        .asString();
        var confirm = Map.of("version", 1, "inputs", "STANDARD");
        var d = peer(api(path + "/confirm", confirm, 200));
        d.purchase(false, false, false);
        var before = api(path + "/graph", null, 200);
        var run = before.get("run");
        assertThat(run.get("assessment").get("decision").asString()).isEqualTo("REQUIRE_APPROVAL");
        var approve = Map.of(
                "version",
                2,
                "eventId",
                d.request,
                "requestHash",
                run.get("requestHash").asString());
        String change = switch (damage) {
            case "EVENT" ->
                "UPDATE execution_events SET output_summary=output_summary || '{\"amountMinor\":\"1\"}'::jsonb WHERE task_id=:task AND event_type='EXEC_REQ'";
            case "ROOT" ->
                "UPDATE execution_events SET output_summary=output_summary-'intakeVersion' WHERE task_id=:task AND event_type='ROOT'";
            case "MESSAGE" ->
                "UPDATE evidence_messages SET raw_body=raw_body||decode('20','hex') WHERE task_id=:task AND kind='run-end'";
            case "MANDATE" ->
                "UPDATE procurement_mandates SET envelope=envelope||decode('20','hex') WHERE task_id=:task";
            case "AUTH" ->
                "UPDATE execution_events SET input_summary=input_summary-'mandateExpires' WHERE task_id=:task AND event_type='AUTHORIZE'";
            default -> throw new AssertionError();
        };
        assertThat(jdbc.sql(change).param("task", d.task).update()).isOne();
        var rows = versions(d.task);
        var damaged = api(path + "/graph", null, 200);
        assertThat(before.at("/integrity/trusted").asBoolean()).isTrue();
        assertThat(damaged.get("integrity").get("trusted").asBoolean()).isFalse();
        assertThat(damaged.at("/integrity/unverifiedSegments").toString()).contains(issue);
        assertThat(damaged.get("dependencies")).isEqualTo(before.get("dependencies"));
        assertThat(damaged.get("events").size()).isEqualTo(before.get("events").size());
        if (damage.equals("EVENT")) assertThat(damaged.get("events").toString()).contains("\"amountMinor\":\"1\"");
        if (!damage.equals("AUTH")) {
            var unsafe = damaged.get("run");
            assertThat(unsafe.get("state").asString()).isEqualTo("ENDED");
            assertThat(unsafe.get("gaps").toString()).contains("UNTRUSTED_EVIDENCE");
            for (String field : List.of("assessment", "requestId", "requestHash", "outcome"))
                assertThat(unsafe.get(field).isNull()).isTrue();
        }
        try (var http = HttpClient.newHttpClient()) {
            var other = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + web + "/api/tasks" + path + "/graph"))
                    .header("Cookie", "agent_trust_owner=" + "b".repeat(64))
                    .build();
            assertThat(http.send(other, HttpResponse.BodyHandlers.discarding()).statusCode())
                    .isEqualTo(404);
        }
        assertThat(api(path + "/graph", null, 200)).isEqualTo(damaged);
        assertThat(versions(d.task)).isEqualTo(rows);
        api(path + "/approve", approve, 409);
        api(path + "/confirm", confirm, 409);
        assertThat(versions(d.task)).isEqualTo(rows);
    }

    private List<String> versions(UUID id) {
        return jdbc.sql("""
                SELECT 'task'||xmin::text FROM tasks WHERE id=:id
                UNION ALL SELECT 'grant'||xmin::text FROM authorizations WHERE task_id=:id
                UNION ALL SELECT 'event'||xmin::text FROM execution_events WHERE task_id=:id
                UNION ALL SELECT 'edge'||xmin::text FROM execution_event_dependencies WHERE task_id=:id
                UNION ALL SELECT 'raw'||xmin::text FROM evidence_messages WHERE task_id=:id
                UNION ALL SELECT 'permit'||xmin::text FROM procurement_mandates WHERE task_id=:id
                UNION ALL SELECT 'order'||xmin::text FROM orders WHERE task_id=:id
                UNION ALL SELECT 'payment'||xmin::text FROM mock_payments WHERE task_id=:id
                ORDER BY 1
                """).param("id", id).query(String.class).list();
    }
}
