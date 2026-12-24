package com.agenttrust.trace;

import static com.agenttrust.protocol.Wire.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.contract.Contract.*;
import com.agenttrust.ledger.FieldProvenance;
import com.agenttrust.protocol.Registry;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FieldGraphTest extends FieldFixture {
    @Test
    void ambiguousCopiesStayMaskedEvenWhenRenamed() {
        var a = note(true);
        var b = note(false);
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
}
