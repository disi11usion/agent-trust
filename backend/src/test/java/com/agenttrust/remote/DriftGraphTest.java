package com.agenttrust.remote;

import static com.agenttrust.remote.DriftAnalysis.*;
import static com.agenttrust.remote.FieldGraph.*;
import static org.assertj.core.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DriftGraphTest {
    @ParameterizedTest
    @CsvSource({"2,3,CHANGED", "3,3,REPEATED", "3,2,RESTORED", "3,4,CHANGED_AGAIN"})
    void observationIsAboutEvidenceNotAnInferredEdit(String sent, String actual, Outcome expected) {
        assertThat(DriftEvidence.classify(!sent.equals("2"), false, "2", sent, actual))
                .isEqualTo(expected);
    }

    Edge edge(String from, String to, Meaning meaning) {
        return new Edge(from, to, Relation.COPIED_FROM, meaning, "self.x", null);
    }

    Observation change(String id, Outcome outcome) {
        var event = UUID.randomUUID();
        return new Observation(
                id,
                Stage.TRANSFER,
                event,
                "A",
                event,
                event,
                "A",
                "B",
                "source",
                event,
                "x",
                id,
                event,
                "y",
                "B",
                null,
                null,
                null,
                true,
                outcome);
    }

    @Test
    void firstOnEachIndependentPathAndNoDuplicateDiamond() {
        var a = edge("s", "a", Meaning.EXPECTED);
        var b = edge("s", "b", Meaning.EXPECTED);
        var c = edge("b", "c", Meaning.EXPECTED);
        var graph = new DriftGraph(new FieldGraph(
                List.of(),
                List.of(
                        a,
                        b,
                        c,
                        edge("a", "l", Meaning.MATCHED),
                        edge("a", "r", Meaning.MATCHED),
                        edge("l", "join", Meaning.DECLARED),
                        edge("r", "join", Meaning.DECLARED),
                        edge("c", "join", Meaning.DECLARED),
                        edge("s", "clean", Meaning.MATCHED),
                        edge("r", "unknown", Meaning.CANDIDATE)),
                List.of()));
        var changes = Map.of(
                a,
                List.of(change("a", Outcome.REPEATED)),
                b,
                List.of(change("b", Outcome.REPEATED)),
                c,
                List.of(change("c", Outcome.REPEATED)));
        var order = graph.upstream(List.of("join"));
        assertThat(order).doesNotHaveDuplicates().doesNotContain("clean", "unknown");
        assertThat(graph.frontier(order, changes).first()).containsExactlyInAnyOrder("a", "b");
        var effects = graph.downstream(changes.values());
        assertThat(effects)
                .doesNotHaveDuplicates()
                .contains(new Impact("join", Mode.DECLARED), new Impact("unknown", Mode.INTERRUPTED));
        assertThat(effects)
                .noneMatch(i -> i.nodeId().equals("clean") || i.nodeId().equals("s"));
    }

    @Test
    void recoveryDoesNotTurnIntoConfirmedPropagation() {
        var graph = new DriftGraph(
                new FieldGraph(List.of(), List.of(edge("restored", "next", Meaning.MATCHED)), List.of()));
        assertThat(graph.downstream(List.of(List.of(change("restored", Outcome.RESTORED)))))
                .containsExactly(new Impact("restored", Mode.INTERRUPTED));
    }
}
