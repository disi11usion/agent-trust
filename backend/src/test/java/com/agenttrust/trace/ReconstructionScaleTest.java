package com.agenttrust.trace;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenttrust.authorization.AuthorizationRepository;
import com.agenttrust.evidence.CallJournal;
import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceGraph;
import com.agenttrust.evidence.EvidenceRecorder;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.evidence.PlatformKeys;
import com.agenttrust.procurement.ProcurementDomain;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.procurement.demo.ScenarioRuntime;
import com.agenttrust.task.TaskRepository;
import java.util.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=ephemeral-test"
        })
@Transactional
class ReconstructionScaleTest {
    @Autowired
    EvidenceRepository store;

    @Autowired
    TaskRepository tasks;

    @Autowired
    ProcurementDomain procurement;

    @Autowired
    AuthorizationRepository authorizations;

    @Autowired
    TraceReconstructor reconstructor;

    @Autowired
    CallJournal journal;

    @Autowired
    PlatformKeys keys;

    @org.junit.jupiter.api.Test
    void enforcesLimitsWithoutRecursion() {
        var request = "比较两家商户，购买最低价的同款机械键盘，预算500元";
        var intent = procurement.intent(request);
        var task = tasks.create(UUID.randomUUID().toString(), request, ProcurementDomain.ID);
        authorizations.appendIntent(task.id(), 1, intent);
        var writer = new EvidenceRecorder(store, journal, keys, procurement.evidenceProfile(), task.id(), List.of());
        writer.root(task.userId(), task.originalRequest(), procurement.rulesVersion());
        var grant = authorizations.authorize(task, 1, intent);
        var parent = writer.authorize(
                grant.id(),
                grant.version(),
                procurement.authorizationScope(task.originalRequest(), intent, grant, null));
        for (int i = 0; i < 21; i++) {
            var call = writer.accept("PlannerAgent", "PLAN", parent);
            parent = writer.step(Evidence.Kind.DECISION, call, Map.of(), Evidence.Source.AGENT_GENERATED);
        }
        var events = store.events(task.id(), 65);
        var edges = store.edges(task.id(), 65);
        assertThat(new EvidenceGraph(task.id(), events.get(63).id(), events.subList(0, 64), store.edges(task.id(), 64))
                        .errors)
                .isEmpty();
        assertThat(new EvidenceGraph(task.id(), parent.id(), events, edges).errors)
                .containsExactly("DEPTH_LIMIT");
        assertThat(new EvidenceGraph(task.id(), parent.id(), Collections.nCopies(1025, parent), edges).errors)
                .contains("GRAPH_LIMIT");
        assertThat(new EvidenceGraph(task.id(), parent.id(), events, Collections.nCopies(4097, edges.getFirst()))
                        .errors)
                .contains("GRAPH_LIMIT");
    }

    @ParameterizedTest
    @ValueSource(ints = {10, 50, 100, 500, 1000})
    void reconstructsSignedPrefix(int size) {
        for (int run = 0; run < 4; run++) sample(size, run);
    }

    private void sample(int size, int run) {
        long start = System.nanoTime();
        String owner = UUID.randomUUID().toString();
        var intent = procurement.intent("比较两家商户，购买最低价的同款机械键盘，预算500元");
        var task = tasks.create(owner, "比较两家商户，购买最低价的同款机械键盘，预算500元", ProcurementDomain.ID);
        authorizations.appendIntent(task.id(), 1, intent);
        var recorder = new EvidenceRecorder(store, journal, keys, procurement.evidenceProfile(), task.id(), List.of());
        recorder.root(owner, task.originalRequest(), procurement.rulesVersion());
        var grant = authorizations.authorize(task, 1, intent);
        var auth = recorder.authorize(
                grant.id(),
                grant.version(),
                procurement.authorizationScope(task.originalRequest(), intent, grant, null));
        Evidence current;
        if (size == 10) {
            var planner = recorder.accept("PlannerAgent", "PLAN", auth);
            var plan = recorder.step(Evidence.Kind.DECISION, planner, Map.of(), Evidence.Source.AGENT_GENERATED);
            recorder.accept("SearchAgent-A", "SEARCH", plan);
            var order = recorder.accept("OrderAgent", "CREATE_ORDER", plan);
            current = recorder.step(
                    Evidence.Kind.EXEC_REQ, order, Map.of("amountMinor", "48600"), Evidence.Source.AGENT_GENERATED);
        } else {
            // Sibling calls sharing a parent with real data dependencies and a second hop.
            int remaining = size - 20;
            while (remaining >= 4) {
                Evidence caller = auth;
                int depth = Math.min(4, remaining / 4);
                for (int hop = 0; hop < depth; hop++) {
                    var call = recorder.accept("PlannerAgent", "PLAN", caller, Map.of("lookup", "catalog-metadata"));
                    var result = recorder.step(
                            Evidence.Kind.INGEST,
                            call,
                            Map.of("catalog", Integer.toString(remaining)),
                            Evidence.Source.EXTERNAL_UNTRUSTED);
                    caller = recorder.step(
                            Evidence.Kind.RETURN,
                            result,
                            result.output(),
                            Evidence.Source.DERIVED,
                            new EvidenceRecorder.Ref(Evidence.Relation.DATA, result));
                    remaining -= 4;
                }
            }
            if (remaining == 2) recorder.accept("PlannerAgent", "PLAN", auth);
            current = new ScenarioRuntime(recorder).proposeOrder(auth, Scenario.STANDARD);
        }
        assertThat(current.eventNo()).isEqualTo(size);
        var times = new LinkedHashMap<String, Long>();
        long recorded = System.nanoTime();
        var timeline = store.events(task.id(), size);
        var edges = store.edges(task.id(), size);
        times.put("read", System.nanoTime());
        var report = reconstructor.reconstruct(
                procurement, task.id(), current.id(), timeline, edges, phase -> times.put(phase, System.nanoTime()));
        long stop = System.nanoTime();
        assertThat(report.integrity().trusted()).isTrue();
        assertThat(report.businessCompleteness()).isEqualTo(size != 10);
        if (size == 10) assertThat(report.missingEvidence()).contains("PLAN_SOURCES", "COMPARISON_RESULT");
        if (run == 0) return;
        long previous = recorded;
        var sample = new StringBuilder("TRACE_SCALE nodes=" + size + " edges=" + edges.size() + " run=" + run
                + " recordUs=" + (recorded - start) / 1000);
        for (var entry : times.entrySet()) {
            sample.append(" ").append(entry.getKey()).append("Us=").append((entry.getValue() - previous) / 1000);
            previous = entry.getValue();
        }
        System.out.println(sample + " totalUs=" + (stop - recorded) / 1000);
    }
}
