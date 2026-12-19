package com.agenttrust.trace;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenttrust.evidence.*;
import com.agenttrust.procurement.demo.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/** Pair both modes on the same database snapshot; exclude prefix priming from the append measurements. */
class IncrementalCostTest extends TraceTestSupport {
    @Autowired
    PlatformKeys keys;

    @Autowired
    HistoryAnchors anchors;

    @Autowired
    TraceReconstructor reconstructor;

    record Sample(TraceReport report, long verifyUs, long totalUs) {}

    @ParameterizedTest
    @ValueSource(ints = {20, 80, 320})
    void compare(int size) {
        var task = service.submit(user, "比较两家商户，购买最低价的同款机械键盘，预算500元").task();
        var run = workflow.confirm(task.id(), user, 1, procurement.id());
        HistoryCostTest.branches(run.writer(), run.authorization(), (size - 20) / 3, 5);
        var target = new ScenarioRuntime(run.writer()).proposeOrder(run.authorization(), Scenario.STANDARD);
        assertThat(target.eventNo()).isEqualTo(size);
        HistoryCostTest.branches(run.writer(), run.authorization(), 1, 1);
        var full = new EvidenceVerifier(keys, anchors, EvidenceVerifier.Mode.FULL);
        for (int round = 0; round < 6; round++) {
            var fast = new EvidenceVerifier(keys, anchors, EvidenceVerifier.Mode.INCREMENTAL);
            var cold = sample(fast, target, size);
            assertThat(cold.report().businessCompleteness()).isTrue();
            for (int delta : new int[] {0, 3}) {
                var first = sample(round % 2 == 0 ? full : fast, target, size + delta);
                var second = sample(round % 2 == 0 ? fast : full, target, size + delta);
                var reference = round % 2 == 0 ? first : second;
                var incremental = round % 2 == 0 ? second : first;
                assertThat(reference.report()).isEqualTo(cold.report()).isEqualTo(incremental.report());
                if (round > 0)
                    System.out.printf(
                            "VERIFY25 nodes=%d append=%d coldUs=%d fullVerifyUs=%d fastVerifyUs=%d fullTotalUs=%d fastTotalUs=%d%n",
                            size,
                            delta,
                            cold.totalUs(),
                            reference.verifyUs(),
                            incremental.verifyUs(),
                            reference.totalUs(),
                            incremental.totalUs());
            }
        }
    }

    private EvidenceGraph load(Evidence target, int limit) {
        return new EvidenceGraph(
                target.taskId(),
                target.id(),
                evidence.events(target.taskId(), limit),
                evidence.edges(target.taskId(), limit));
    }

    private Sample sample(EvidenceVerifier validator, Evidence target, int limit) {
        long start = System.nanoTime();
        var graph = load(target, limit);
        long loaded = System.nanoTime();
        var integrity = validator.verify(graph, procurement.id());
        long verified = System.nanoTime();
        var report = reconstructor.describe(
                procurement, target.taskId(), target.id(), graph.prefix(target), integrity, _ -> {});
        long end = System.nanoTime();
        assertThat(graph.timeline).hasSize(limit);
        assertThat(integrity.trusted()).isTrue();
        return new Sample(report, (verified - loaded) / 1000, (end - start) / 1000);
    }
}
