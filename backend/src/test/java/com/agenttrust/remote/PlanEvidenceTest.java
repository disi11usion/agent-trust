package com.agenttrust.remote;

import static com.agenttrust.remote.PurchaseDriver.*;
import static org.assertj.core.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class PlanEvidenceTest extends ExternalSupport {
    private UUID plan(PurchaseDriver d, List<UUID> refs) throws Exception {
        var i = d.planning();
        i.put("upstream", refs);
        return d.finish(d.register(i), refs, Map.of("sources", "A,B,C"), false);
    }

    @Test
    void signedFailureCanBeReferencedAgainWithoutLosingItsEdges() throws Exception {
        var path = submit();
        var d = peer(api(path + "/confirm", Map.of("version", 1, "inputs", "OUT_OF_STOCK"), 200));
        var first = plan(d, List.of());
        var search = d.intent(
                "SearchAgent-A",
                "SEARCH",
                List.of(first),
                List.of(Map.of("productId", "KB-1", "merchantId", "A", "probe", "true")));
        var failure = d.finish(d.register(search), List.of(first), Map.of("error", "NO_STOCK"), false);
        var refs = List.of(first, failure);
        plan(d, refs);
        assertThat(api(path + "/graph", null, 200).at("/run/gaps").toString()).doesNotContain("REUSED_REPLAN_FAILURE");
        var repeated = plan(d, refs);
        var graph = api(path + "/graph", null, 200);
        assertThat(graph.at("/run/gaps").toString()).contains("REUSED_REPLAN_FAILURE");
        assertThat(events.edges(d.task, Long.MAX_VALUE))
                .filteredOn(e -> e.eventId().equals(repeated) && e.kind().name().equals("DATA"))
                .extracting(e -> e.upstreamId())
                .containsExactlyInAnyOrder(first, failure);
    }

    @Test
    void agentFailureAndOlderPlanAreAllowedButNotMerchantProof() throws Exception {
        var path = submit();
        var d = peer(api(path + "/confirm", Map.of("version", 1, "inputs", "STANDARD"), 200));
        var first = plan(d, List.of());
        var failure = d.finish(d.register(d.planning()), List.of(), Map.of("error", "FAILED"), false);
        var next = plan(d, List.of(first, failure));
        assertThat(api(path + "/graph", null, 200).at("/run/gaps").toString()).contains("ATYPICAL_REPLAN_REASON");
        for (var refs : List.of(List.of(first, next), List.of(failure, first), List.of(first, UUID.randomUUID()))) {
            var invalid = d.planning();
            invalid.put("upstream", refs);
            reject("calls", wire(ORCH, "call-intent", invalid), 400, "REFERENCE");
        }
    }
}
