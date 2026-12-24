package com.agenttrust.remote;

import static com.agenttrust.remote.BackwardTrace.*;
import static com.agenttrust.remote.BackwardTrace.Kind.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.*;
import org.junit.jupiter.api.Test;

class BackwardTraceTest {
    private final UUID root = UUID.randomUUID(),
            a = UUID.randomUUID(),
            b = UUID.randomUUID(),
            result = UUID.randomUUID(),
            unused = UUID.randomUUID();

    @Test
    void sharedInputsAndDifferentRelationsDoNotDuplicateEvents() {
        var graph = List.of(
                new Relation(root, a, INVOCATION),
                new Relation(root, b, INVOCATION),
                new Relation(a, result, DATA),
                new Relation(a, result, SELECTED),
                new Relation(b, result, DECISION),
                new Relation(unused, result, PROVIDED),
                new Relation(unused, result, UNUSED));
        assertThat(upstream(root, graph)).containsExactly(root);
        assertThat(upstream(a, graph)).containsExactlyInAnyOrder(root, a);
        assertThat(upstream(result, graph)).containsExactlyInAnyOrder(root, a, b, result);
    }

    @Test
    void runContextAloneDoesNotConsumeThePreviouslyConfirmedRequest() {
        var graph = List.of(
                new Relation(root, a, AUTHORIZATION), new Relation(b, a, CONFIRMS), new Relation(a, result, RUN));
        assertThat(upstream(a, graph)).containsExactlyInAnyOrder(root, a, b);
        assertThat(upstream(result, graph)).containsExactlyInAnyOrder(root, a, result);
    }
}
