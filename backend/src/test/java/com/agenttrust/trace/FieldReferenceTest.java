package com.agenttrust.trace;

import static com.agenttrust.protocol.Wire.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenttrust.contract.Contract.Action;
import com.agenttrust.contract.Review;
import com.agenttrust.ledger.HistoryFixture;
import com.agenttrust.ledger.Inspection;
import java.util.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FieldReferenceTest extends FieldFixture {
    @ParameterizedTest
    @ValueSource(strings = {"copied", "selected", "computed"})
    void signedFailureCanSupplyAField(String origin) {
        var call = event("ACCEPT", "LOOK", obj(kv("inputs", List.of())));
        var failure = event("FAILURE", "LOOK", obj(kv("content", Map.of("error", "NO_DATA"))));
        var action = new Action("LOOK", "query", Map.of(), null, null, 1000, 0, null, List.of("NO_DATA"));
        HistoryFixture.inspect(h, failure.id(), new Inspection(call, action, List.of(), null));
        project(failure);
        var result = result(
                "USE",
                Map.of("outcome", field(origin, "LOOK.error")),
                Map.of("outcome", "NO_DATA"),
                List.of(failure),
                origin.equals("selected") ? failure : null);
        var row = project(result);
        assertThat(str(row.get("lineage").get(0), "state"))
                .isEqualTo(origin.equals("computed") ? "DECLARED" : "VERIFIED");
        var graph = report.graph();
        assertThat(graph.issues()).isEmpty();
        assertThat(graph.edges()).hasSize(1);
        assertThat(graph.nodes())
                .anyMatch(n -> n.eventId().equals(failure.id())
                        && n.agentId().equals("Reporter")
                        && n.position().name().equals("FAILURE")
                        && n.field().equals("error")
                        && n.value().equals("NO_DATA"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void duplicateReferenceIsIndependentOfPresence(boolean present) {
        var inputs = present ? Map.of("n", "2") : Map.<String, String>of();
        var call = event("ACCEPT", "COUNT", obj(kv("inputs", List.of()), kv("parameters", inputs)));
        var action = new Action(
                "COUNT",
                "query",
                Map.of("tally", field("computed", "input.n", "input.n")),
                null,
                null,
                1000,
                0,
                null,
                null);
        var values = Map.of("tally", "4");
        var row = event("RETURN", "COUNT", obj(kv("content", values)));
        var findings = Review.check(action, inputs, List.of(), null, values, Map.of());
        HistoryFixture.inspect(h, row.id(), new Inspection(call, action, findings, null));
        project(row);
        assertThat(findings.getFirst().state()).isEqualTo(present ? "DECLARED" : "MISSING");
        assertThat(report.graph().issues()).hasSize(present ? 0 : 1);
        assertThat(report.graph().edges()).hasSize(present ? 1 : 0);
        assertThat(action.output().get("tally").from()).hasSize(2);
    }
}
