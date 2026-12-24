package com.agenttrust.remote;

import static com.agenttrust.remote.Wire.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.contract.Contract.*;
import com.agenttrust.contract.Review;
import com.agenttrust.remote.CallResults.Inspection;
import com.agenttrust.remote.EvidenceEvent.Stored;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

class FieldGraphTest {
    final TaskHistory h = new TaskHistory(null, UUID.randomUUID(), "owner");
    final ReportFields report = new ReportFields(h);
    final String secret = "hidden-note";

    static Field field(String origin, String... refs) {
        return new Field("text", origin, List.of(refs), true, false, false);
    }

    Stored event(String type, String name, JsonNode body) {
        var event = new EvidenceEvent(
                UUID.randomUUID(),
                h.task,
                h.all.size() + 1,
                null,
                UUID.randomUUID(),
                1,
                "Reporter",
                type,
                name,
                "SIGNED",
                obj(),
                body.path("content"),
                1);
        var row = new Stored(event, "", "", null, null, body, null);
        h.add(row);
        return row;
    }

    Stored result(
            String name, Map<String, Field> output, Map<String, String> content, List<Stored> used, Stored selected) {
        var inputs = used.stream()
                .map(e -> obj(kv("event", e.id()), kv("fields", e.content())))
                .toList();
        var call = event("ACCEPT", name, obj(kv("inputs", inputs), kv("parameters", obj())));
        var action = new Action(name, "query", output, null, null, 1000, 0, null, null);
        String choice = selected == null ? null : selected.id().toString();
        var row = event("RETURN", name, obj(kv("content", content), kv("selected", choice)));
        var findings =
                Review.check(action, Map.of(), used.stream().map(Stored::source).toList(), choice, content, Map.of());
        h.inspections.put(row.id(), new Inspection(call, action, findings, null));
        return row;
    }

    Stored note(boolean hidden) {
        return result(
                "REPORT",
                Map.of("note", new Field("text", "generated", List.of(), false, hidden, true)),
                Map.of("note", hidden ? secret : "public"),
                List.of(),
                null);
    }

    JsonNode project(Stored row) {
        var out = obj();
        report.project(out, row);
        return out;
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void ambiguousCopiesStayMaskedEvenWhenRenamed(boolean otherSecret) {
        var a = note(true);
        var b = note(otherSecret);
        project(a);
        project(b);
        var relay = result(
                "RELAY",
                Map.of("alias", field("copied", "REPORT.note"), "again", field("copied", "self.alias")),
                Map.of("alias", secret, "again", secret),
                List.of(a, b),
                null);
        var out = project(relay);
        assertThat(out.toString()).doesNotContain(secret);
        assertThat(out.get("lineage").get(0).get("sensitive").asBoolean()).isTrue();
        assertThat(FieldProvenance.visibleParameters(h, relay)).isEmpty();
        assertThat(report.graph().edges().stream().filter(e -> e.meaning() == FieldGraph.Meaning.CANDIDATE))
                .hasSize(2);
        assertThat(relay.event().output().get("alias").asString()).isEqualTo(secret);
        var last = result(
                "LAST", Map.of("text", field("copied", "RELAY.again")), Map.of("text", secret), List.of(relay), null);
        assertThat(project(last).toString()).doesNotContain(secret);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void onlySelectedCandidateControlsDisclosure(boolean hidden) {
        var a = note(true);
        var b = note(false);
        project(a);
        project(b);
        var selected = hidden ? a : b;
        var out = project(result(
                "PICK",
                Map.of("choice", field("selected", "REPORT.note")),
                Map.of("choice", selected.content().get("note")),
                List.of(a, b),
                selected));
        assertThat(out.toString()).doesNotContain(secret);
        assertThat(out.get("content").has("choice")).isEqualTo(!hidden);
    }

    @Test
    void missingComputedInputRemainsIdentifiable() {
        var s = result(
                "SCHEDULE",
                Map.of("start", field("computed", "LOOKUP.busy", "input.windowStart")),
                Map.of("start", "noon"),
                List.of(),
                null);
        var row = project(s).get("lineage").get(0);
        assertThat(str(row, "state")).isEqualTo("MISSING");
        assertThat(str(row.get("provenance"), "kind")).isEqualTo("AGENT_COMPUTED");
        assertThat(report.graph().issues())
                .extracting(FieldGraph.Issue::reference)
                .containsExactlyInAnyOrder("LOOKUP.busy", "input.windowStart");
    }

    @Test
    void missingResultIsNotAFormulaOrAConfidentialOutput() {
        var a = note(true);
        project(a);
        var computed = result(
                "CALC",
                Map.of("summary", field("computed", "REPORT.note", "OTHER.absent")),
                Map.of("summary", "count"),
                List.of(a),
                null);
        var row = project(computed);
        var line = row.get("lineage").get(0);
        assertThat(row.toString()).doesNotContain(secret);
        assertThat(str(line, "actual")).isEqualTo("count");
        assertThat(str(line, "state")).isEqualTo("MISSING");
        assertThat(str(line.get("provenance"), "kind")).isEqualTo("AGENT_COMPUTED");
        assertThat(report.graph().issues())
                .extracting(FieldGraph.Issue::reference)
                .containsExactly("OTHER.absent");
        assertThat(report.graph().edges()).hasSize(1);
    }

    @Test
    void missingOptionalSensitiveInputProtectsCopiesIncludingResultDrift() {
        var missing = result(
                "REPORT",
                Map.of("note", new Field("text", "generated", List.of(), true, true, true)),
                Map.of(),
                List.of(),
                null);
        project(missing);
        var relay = result(
                "RELAY",
                Map.of("alias", field("copied", "REPORT.note")),
                Map.of("alias", secret),
                List.of(missing),
                null);
        assertThat(project(relay).toString()).doesNotContain(secret);
        assertThat(report.graph().issues())
                .extracting(FieldGraph.Issue::reason)
                .containsExactly(FieldGraph.Reason.MISSING_FIELD);
        var changed = result(
                "NEXT",
                Map.of("text", field("copied", "RELAY.alias")),
                Map.of("text", "changed-private"),
                List.of(relay),
                null);
        var out = project(changed);
        assertThat(out.toString()).doesNotContain(secret, "changed-private");
        assertThat(str(out.get("lineage").get(0), "state")).isEqualTo("PARAMETER_DRIFT");
    }

    @Test
    void aCycleIsRejectedEvenForAnInvalidInMemoryContract() {
        var cycle = result(
                "BAD",
                Map.of("x", field("copied", "self.y"), "y", field("copied", "self.x")),
                Map.of("x", "value", "y", "value"),
                List.of(),
                null);
        assertThatThrownBy(() -> project(cycle)).isInstanceOf(Registry.Denied.class);
    }

    @Test
    void undeclaredOutputEndsWithoutInventingAnOrigin() {
        var e = result("DATA", Map.of("note", field("")), Map.of("note", "text"), List.of(), null);
        var row = project(e);
        assertThat(str(row.get("lineage").get(0), "origin")).isEqualTo("undeclared");
        assertThat(report.graph().nodes()).hasSize(1);
        assertThat(report.graph().edges()).isEmpty();
        assertThat(report.graph().issues()).isEmpty();
    }
}
