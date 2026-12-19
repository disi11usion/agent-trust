package com.agenttrust.trace;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenttrust.evidence.*;
import com.agenttrust.procurement.demo.*;
import java.util.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

/** Vary only one dimension against a real, complete two-merchant request. */
class HistoryCostTest extends TraceTestSupport {
    @Autowired
    TraceReconstructor reconstructor;

    @ParameterizedTest
    @CsvSource({"0,0,0", "20,1,0", "20,5,0", "20,20,0", "100,5,0", "0,0,20", "0,0,100"})
    void measure(int prefixCalls, int hops, int suffixCalls) {
        for (int iteration = 0; iteration < 6; iteration++) {
            long start = System.nanoTime();
            var task = service.submit(user, "比较两家商户，购买最低价的同款机械键盘，预算500元").task();
            var confirmed = workflow.confirm(task.id(), user, 1, procurement.id());
            branches(confirmed.writer(), confirmed.authorization(), prefixCalls, hops);
            var target =
                    new ScenarioRuntime(confirmed.writer()).proposeOrder(confirmed.authorization(), Scenario.STANDARD);
            branches(confirmed.writer(), confirmed.authorization(), suffixCalls, 5);
            long captured = System.nanoTime();
            var events = evidence.events(task.id(), Long.MAX_VALUE);
            long rows = System.nanoTime();
            var links = evidence.edges(task.id(), Long.MAX_VALUE);
            long read = System.nanoTime();
            var full = new EvidenceGraph(task.id(), target.id(), events, links);
            long built = System.nanoTime();
            var milestones = new HashMap<String, Long>();
            var integrity = verifier.verify(full, procurement.id(), phase -> milestones.put(phase, System.nanoTime()));
            long verified = System.nanoTime();
            var report = reconstructor.describe(
                    procurement, task.id(), target.id(), full.prefix(target), integrity, _ -> {});
            long end = System.nanoTime();
            assertThat(integrity.trusted()).isTrue();
            assertThat(report.businessCompleteness()).isTrue();
            assertThat(report.executionTimeline()).hasSize(20 + 3 * prefixCalls);
            assertThat(events).hasSize(20 + 3 * (prefixCalls + suffixCalls));
            assertThat(report.current().output()).containsEntry("amountMinor", "48600");
            if (iteration == 0) continue;
            long hashed = milestones.get("hash");
            System.out.printf(
                    "PERF22 prefix=%d hops=%d full=%d capture=%d events=%d edges=%d graph=%d hash=%d signature=%d describe=%d total=%d%n",
                    target.eventNo(),
                    hops,
                    events.size(),
                    (captured - start) / 1000,
                    (rows - captured) / 1000,
                    (read - rows) / 1000,
                    (built - read) / 1000,
                    (hashed - built) / 1000,
                    (verified - hashed) / 1000,
                    (end - verified) / 1000,
                    (end - captured) / 1000);
        }
    }

    // Every additional planning call contributes exactly DELEGATE, ACCEPT and DECISION.
    static void branches(EvidenceRecorder writer, Evidence auth, int calls, int hops) {
        var parent = auth;
        for (int i = 0; i < calls; i++) {
            if (i % hops == 0) parent = auth;
            var accepted = writer.accept("PlannerAgent", "PLAN", parent);
            parent = writer.step(
                    DECISION,
                    accepted,
                    Map.of("sources", auth.output().get("required")),
                    Evidence.Source.AGENT_GENERATED);
        }
    }
}
