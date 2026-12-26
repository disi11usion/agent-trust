package com.agenttrust.trace;

import static com.agenttrust.protocol.Wire.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenttrust.contract.Contract.Action;
import com.agenttrust.contract.Review;
import com.agenttrust.ledger.HistoryFixture;
import com.agenttrust.ledger.Inspection;
import com.agenttrust.ledger.RequiredTransfers;
import java.util.*;
import org.junit.jupiter.api.Test;

class FieldReferenceTest extends FieldFixture {
    @Test
    void signedFailureCanSupplyAComputedField() {
        var call = event("ACCEPT", "LOOK", obj(kv("inputs", List.of())));
        var failure = event("FAILURE", "LOOK", obj(kv("content", Map.of("error", "NO_DATA"))));
        var action = new Action("LOOK", "query", Map.of(), null, null, 1000, 0, null, List.of("NO_DATA"));
        HistoryFixture.inspect(h, failure.id(), new Inspection(call, action, List.of(), null));
        project(failure);
        var result = result(
                "USE",
                Map.of("outcome", field("computed", "LOOK.error")),
                Map.of("outcome", "NO_DATA"),
                List.of(failure),
                null);
        assertThat(RequiredTransfers.missing(h, failure.id())).isEmpty();
        assertThat(RequiredTransfers.missing(h, result.id())).isEmpty();
        var row = project(result);
        assertThat(str(row.get("lineage").get(0), "state")).isEqualTo("DECLARED");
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

    @Test
    void duplicateReferencesProduceOneEdge() {
        var inputs = Map.of("n", "2");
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
        assertThat(findings.getFirst().state()).isEqualTo("DECLARED");
        assertThat(report.graph().issues()).isEmpty();
        assertThat(report.graph().edges()).hasSize(1);
        assertThat(action.output().get("tally").from()).hasSize(2);
    }
}
