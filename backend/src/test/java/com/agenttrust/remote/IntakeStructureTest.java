package com.agenttrust.remote;

import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.*;
import com.agenttrust.evidence.Evidence.Kind;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class IntakeStructureTest extends IntakeSupport {
    @Autowired
    IntakeProofs proofs;

    @Test
    void warmAndFullChecksAgreeAfterStoredEnvelopeChanges(@Autowired EvidenceVerifier verifier) throws Exception {
        var d = driver();
        d.purchase(false, false, false);
        var graph = new EvidenceGraph(
                d.task, d.request, events.events(d.task, Long.MAX_VALUE), events.edges(d.task, Long.MAX_VALUE));
        var trusted = verifier.verify(graph, domain.id());
        assertThat(trusted.trusted()).isTrue();
        assertThat(verifier.verifyFull(graph, domain.id())).isEqualTo(trusted);
        assertThat(jdbc.sql("""
            UPDATE evidence_messages SET response=convert_to(
                jsonb_set(convert_from(response,'UTF8')::jsonb,'{signature}','"invalid"'::jsonb)::text,'UTF8')
            WHERE task_id=:task AND kind='call-intent' AND attempt_id=:attempt
            """)
                        .param("task", d.task)
                        .param("attempt", d.order.attempt())
                        .update())
                .isOne();
        var damaged = verifier.verify(graph, domain.id());
        assertThat(damaged.trusted()).isFalse();
        assertThat(verifier.verifyFull(graph, domain.id())).isEqualTo(damaged);
    }

    @Test
    void structuredFieldsAreRecheckedIndependently() throws Exception {
        var d = driver();
        d.purchase(false, false, false);
        var original = events.events(d.task, Long.MAX_VALUE);
        var links = events.edges(d.task, Long.MAX_VALUE);
        var assertions = new org.assertj.core.api.SoftAssertions();
        for (var example : List.of(
                "SEARCH:planId:ACTIVE_PLAN",
                "SEARCH:tool:SEARCH_INPUT",
                "SEARCH:merchantId:SEARCH_INPUT",
                "SEARCH:productId:SEARCH_RESULT",
                "COMPARE:planId:ACTIVE_PLAN",
                "CREATE_ORDER:sourceId:REQUEST_INPUT",
                "CREATE_ORDER:productId:REQUEST_INPUT",
                "CREATE_ORDER:merchantId:REQUEST_INPUT",
                "CREATE_ORDER:amountMinor:REQUEST_INPUT",
                "CREATE_ORDER:currency:REQUEST_INPUT",
                "CREATE_ORDER:quantity:REQUEST_INPUT",
                "CREATE_ORDER:payee:REQUEST_INPUT")) {
            var cells = example.split(":");
            var start = original.stream()
                    .filter(e -> e.action().equals(cells[0]) && e.eventType() == Kind.ACCEPT)
                    .findFirst()
                    .orElseThrow();
            var changed = new ArrayList<>(original);
            var node = Envelope.JSON.valueToTree(start);
            ((tools.jackson.databind.node.ObjectNode) node.get("input")).put(cells[1], "wrong");
            changed.set(original.indexOf(start), Envelope.JSON.treeToValue(node, Evidence.class));
            var graph = new EvidenceGraph(d.task, d.request, changed, links);
            graph.trace(d.request);
            var gaps = new ArrayList<String>();
            domain.checkEvidence(graph, original.get(1), gaps, new ArrayList<>());
            assertions.assertThat(gaps).as(example).contains(cells[2]);
        }
        assertions.assertAll();
    }

    @Test
    void signedInputsMustMatchBothKindsOfEdges() throws Exception {
        var d = driver();
        d.purchase(false, false, false);
        var list = events.events(d.task, Long.MAX_VALUE);
        var links = events.edges(d.task, Long.MAX_VALUE);
        var graph = new EvidenceGraph(d.task, d.request, list, links);
        assertThat(proofs.verify(graph)).isTrue();
        for (var edge : links) {
            if (edge.kind() != Evidence.Relation.DATA && edge.kind() != Evidence.Relation.DECISION) continue;
            var event = graph.nodes.get(edge.eventId());
            if (event.eventType() == Kind.RETURN) continue;
            var changed = new ArrayList<>(links);
            changed.remove(edge);
            assertThat(proofs.verify(new EvidenceGraph(d.task, d.request, list, changed)))
                    .as("%s %s", event.eventType(), edge.kind())
                    .isFalse();
        }
    }
}
