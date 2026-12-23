package com.agenttrust.remote;

import static com.agenttrust.remote.PurchaseDriver.*;
import static org.assertj.core.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("stress")
class ExternalLimitsTest extends ExternalSupport {
    private void revoke(String path, int count) throws Exception {
        assertThat(api(path + "/graph", null, 200).get("events").size()).isEqualTo(count);
        api(path + "/revoke", Map.of("version", 1), 200);
        var graph = api(path + "/graph", null, 200);
        assertThat(graph.get("events").size()).isEqualTo(count + 1);
        assertThat(graph.get("run").get("state").asString()).isEqualTo("REVOKED");
    }

    @Test
    void tooDeepReplanRollsBackAndDepth64TailCanStillBeRevoked() throws Exception {
        String path = submit();
        var d = peer(api(path + "/confirm", Map.of("version", 1, "inputs", "OUT_OF_STOCK"), 200));
        var plan = Map.of("sources", "A,B,C");
        d.plan = d.finish(d.register(d.planning()), List.of(), plan, false);
        // A plan is at depth 5, then each NO_STOCK and replan pair adds six.
        for (int round = 1; round <= 10; round++) {
            var probe = d.intent(
                    "SearchAgent-A",
                    "SEARCH",
                    List.of(d.plan),
                    List.of(Map.of("merchantId", "A", "productId", "KB-1", "probe", "true")));
            var failure = d.finish(d.register(probe), List.of(d.plan), Map.of("error", "NO_STOCK"), false);
            var refs = List.of(d.plan, failure);
            var next = d.planning();
            next.put("upstream", refs);
            var call = d.register(next);
            if (round < 10) d.plan = d.finish(call, refs, plan, false);
            else {
                var raw = wire(call.agent(), "agent-result", d.output(call, refs, plan));
                reject("results", raw, 429, "DEPTH_LIMIT");
            }
        }
        revoke(path, 84);
    }

    @Test
    void exactEventCountLeavesRoomForReplacementAndRevocation() throws Exception {
        String path = submit();
        var d = peer(api(path + "/confirm", Map.of("version", 1, "inputs", "STANDARD"), 200));
        for (int i = 0; i < 124; i++) d.register(d.planning());
        var call = d.register(d.planning());
        var raw = wire(call.agent(), "agent-result", d.output(call, List.of(), Map.of("sources", "A,B,C")));
        d.result(raw);
        reject("acks", d.ack(call, raw), 429, "EVENT_LIMIT");
        revoke(path, 253);
    }
}
