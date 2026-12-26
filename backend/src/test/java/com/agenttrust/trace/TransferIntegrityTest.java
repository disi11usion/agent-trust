package com.agenttrust.trace;

import static com.agenttrust.protocol.Wire.*;
import static com.agenttrust.trace.FieldFixture.field;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.agenttrust.contract.*;
import com.agenttrust.contract.Contract.*;
import com.agenttrust.ledger.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TransferIntegrityTest extends TransferFixture {
    @Test
    void aNewGrantDoesNotInheritAnEarlierMissingTransfer() {
        var first = copy("ORDER", quote(), null, "2");
        check(first, "INCOMPLETE", 1);
        authorize();
        var second = copy("ORDER", quote(), "2", "2");
        assertThat(check(second, "VERIFIED", 0).ancestorEventIds()).doesNotContain(first.id());
        assertThat(new BackwardTraceBuilder(h).build(first.id(), rows).gaps())
                .extracting(BackwardTrace.Gap::reason)
                .containsExactly("MISSING_TRANSFER");
    }

    @Test
    void unusedOutputDoesNotMakeTheWholeUpstreamResultIncomplete() {
        var source = quote();
        var relay = result(
                "RELAY",
                Map.of("value", field("copied", "QUOTE.value"), "unused", field("copied", "QUOTE.extra")),
                Map.of("value", "2", "unused", "text"),
                List.of(source),
                Map.of(source, Map.of("value", "2")),
                null);
        assertThat(RequiredTransfers.missing(h, relay.id())).hasSize(1);
        check(copy("ORDER", relay, "2", "2"), "VERIFIED", 0);
    }

    @Test
    void missingFieldsAreDistinctAndRepeatedReferencesAreOneDependency() {
        var q = quote();
        var order = result(
                "ORDER",
                Map.of(
                        "value",
                        field("computed", "QUOTE.value", "QUOTE.extra", "QUOTE.value"),
                        "alias",
                        field("copied", "self.value")),
                Map.of("value", "4", "alias", "4"),
                List.of(q),
                Map.of(q, Map.of()),
                null);
        assertThat(check(order, "INCOMPLETE", 2).gaps())
                .extracting(BackwardTrace.Gap::reference)
                .containsExactlyInAnyOrder("QUOTE.value", "QUOTE.extra");
        assertThat(fields.graph().issues()).hasSize(2);
    }

    @Test
    void missingTransferOfSensitiveValueDoesNotDiscloseIt() {
        var source = result(
                "PRIVATE",
                Map.of("value", new Field("text", "generated", List.of(), false, true, true)),
                Map.of("value", "private-text"),
                List.of(),
                Map.of(),
                null);
        var order = copy("ORDER", source, null, "private-text");
        var trace = check(order, "INCOMPLETE", 1);
        assertThat(trace.gaps().toString()).doesNotContain("private-text");
        assertThat(rows.get((int) order.event().eventNo() - 1).toString()).doesNotContain("private-text");
        assertThat(fields.graph().toString()).doesNotContain("private-text");
    }

    @ParameterizedTest
    @CsvSource({
        "2,2,VERIFIED,0,NONE",
        "2,3,PARAMETER_DRIFT,0,CHANGED",
        "3,3,PARAMETER_DRIFT,0,REPEATED",
        "3,2,PARAMETER_DRIFT,0,RESTORED",
        "3,4,PARAMETER_DRIFT,0,CHANGED_AGAIN",
        ",2,INCOMPLETE,1,NONE",
        ",3,PARAMETER_DRIFT,1,CHANGED"
    })
    void triples(String sent, String actual, String reason, int gaps, String outcome) {
        var order = copy("ORDER", quote(), sent, actual);
        var trace = check(order, reason, gaps);
        var analysis = new DriftAnalyzer(h, fields.graph(), rows).analyze(trace, obj(), null, null);
        assertThat(analysis.boundaries().stream().filter(i -> i.reason() == FieldGraph.Reason.MISSING_TRANSFER))
                .hasSize(gaps);
        var observations = analysis.observations();
        assertThat(observations).hasSize(outcome.equals("NONE") ? 0 : outcome.equals("CHANGED_AGAIN") ? 2 : 1);
        assertThat(analysis.firstDrifts()).hasSize(outcome.equals("NONE") ? 0 : 1);
        for (var o : observations) {
            assertThat(o.outcome().name()).isEqualTo(outcome);
            assertThat(o.original()).isEqualTo("2");
            assertThat(o.forwarded()).isEqualTo(sent);
            assertThat(o.actual()).isEqualTo(actual);
        }
    }

    @ParameterizedTest
    @CsvSource({
        "selected,true,VERIFIED,0",
        "selected,false,INCOMPLETE,1",
        "computed,false,INCOMPLETE,1",
        "copied,false,INCOMPLETE,0"
    })
    void candidates(String origin, boolean chooseFirst, String reason, int gaps) {
        var a = quote();
        var b = quote();
        var spec =
                origin.equals("computed") ? field(origin, "QUOTE.value", "QUOTE.value") : field(origin, "QUOTE.value");
        var order = result(
                "ORDER",
                Map.of("value", spec),
                Map.of("value", origin.equals("computed") ? "4" : "2"),
                List.of(a, b),
                Map.of(a, Map.of("value", "2"), b, Map.of("extra", "text")),
                origin.equals("selected") ? (chooseFirst ? a : b) : null);
        check(order, reason, gaps);
        var issues = fields.graph().issues();
        assertThat(issues.stream().filter(i -> i.reason() == FieldGraph.Reason.MISSING_TRANSFER))
                .hasSize(gaps);
        if (origin.equals("copied"))
            assertThat(issues).extracting(FieldGraph.Issue::reason).containsExactly(FieldGraph.Reason.AMBIGUOUS_COPY);
    }

    @Test
    void aParallelCopyCannotRepairOrContaminateTheChosenPath() {
        var q = quote();
        var broken = copy("RELAY", q, null, "2");
        var complete = copy("RELAY", q, "2", "2");
        var order = copy("ORDER", broken, "2", "2");
        var trace = check(order, "INCOMPLETE", 1);
        assertThat(trace.gaps().getFirst().eventId()).isEqualTo(broken.id());
        assertThat(rows.get((int) order.event().eventNo() - 1)
                        .at("/lineage/0/provenance/kind")
                        .asString())
                .isEqualTo("UNRESOLVED");
        var other = result(
                "ORDER",
                Map.of("value", field("copied", "RELAY.value")),
                Map.of("value", "2"),
                List.of(complete),
                Map.of(complete, complete.content(), broken, Map.of()),
                null);
        assertThat(check(other, "VERIFIED", 0).ancestorEventIds()).doesNotContain(broken.id());
    }
}
