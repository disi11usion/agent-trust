package com.agenttrust.trace;

import java.util.*;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
        "agenttrust.keys=ephemeral-test"
})
@Transactional
class ReconstructionScaleTest {
    @Autowired EvidenceRepository store;
    @Autowired ProcurementRepository tasks;
    @Autowired TraceReconstructor reconstructor;
    @Autowired PlatformKeys keys;
    @Autowired ProcurementService service;
    @Autowired DiagnosticService diagnostics;
    @Autowired TraceService traces;
    @Autowired EvidenceVerifier verifier;

    @org.junit.jupiter.api.Test
    void enforcesLimitsWithoutRecursion() {
        var intent = new Intent(Intent.Type.PURCHASE_PRODUCT,"A,B",50000L);
        var task = tasks.create(UUID.randomUUID().toString(),"Depth",intent);
        var writer = new EvidenceRecorder(store,keys,task.id(),List.of());
        writer.root(task.userId(),task.originalRequest());
        var parent = writer.authorize(tasks.authorize(task,1,intent),intent,null);
        for (int i=0;i<21;i++) {
            var call = writer.accept("PlannerAgent","PLAN",parent);
            parent = writer.step(Evidence.Kind.DECISION,call,Map.of(),Evidence.Source.AGENT_GENERATED);
        }
        var events = store.events(task.id(),65);
        var edges = store.edges(task.id(),65);
        assertThat(new EvidenceGraph(task.id(),events.get(63).id(),events.subList(0,64),store.edges(task.id(),64)).errors).isEmpty();
        assertThat(new EvidenceGraph(task.id(),parent.id(),events,edges).errors).containsExactly("DEPTH_LIMIT");
        assertThat(new EvidenceGraph(task.id(),parent.id(),Collections.nCopies(1025,parent),edges).errors).contains("GRAPH_LIMIT");
        assertThat(new EvidenceGraph(task.id(),parent.id(),events,Collections.nCopies(4097,edges.getFirst())).errors).contains("GRAPH_LIMIT");
    }

    @ParameterizedTest
    @ValueSource(ints={10,50,100,500,1000})
    void reconstructsSignedPrefix(int size) {
        String owner = UUID.randomUUID().toString();
        var intent = new Intent(Intent.Type.PURCHASE_PRODUCT,"A,B",50000L);
        var task = tasks.create(owner,"比较两家商户，购买最低价的同款机械键盘，预算500元",intent);
        var recorder = new EvidenceRecorder(store,keys,task.id(),List.of());
        recorder.root(owner,task.originalRequest());
        var auth = recorder.authorize(tasks.authorize(task,1,intent),intent,null);
        Evidence current;
        if (size==10) {
            var planner = recorder.accept("PlannerAgent","PLAN",auth);
            var plan = recorder.step(Evidence.Kind.DECISION,planner,Map.of(),Evidence.Source.AGENT_GENERATED);
            recorder.accept("SearchAgent-A","SEARCH",plan);
            var order = recorder.accept("OrderAgent","CREATE_ORDER",plan);
            current = recorder.step(Evidence.Kind.EXEC_REQ,order,Map.of("amountMinor","48600"),Evidence.Source.AGENT_GENERATED);
        } else {
            for (int i=20;i<size;i+=2) recorder.accept("PlannerAgent","PLAN",auth);
            current = new ProcurementRuntime(recorder).proposeOrder(auth,ProcurementRuntime.Inputs.STANDARD);
        }
        assertThat(current.eventNo()).isEqualTo(size);
        var reference = service.submit(owner,"比较两家商户，购买最低价的同款机械键盘，预算500元").task();
        var allowed = service.confirm(reference.id(),owner,1,ProcurementRuntime.Inputs.STANDARD);
        service.execute(allowed.paymentRequestId(),owner);
        var baseline = diagnostics.sample(reference.id(),owner,true);
        for (int run=0;run<2;run++) {
            var times = new LinkedHashMap<String,Long>();
            long start = System.nanoTime();
            var timeline = store.events(task.id(),size);
            var edges = store.edges(task.id(),size);
            times.put("read",System.nanoTime());
            var report = reconstructor.reconstruct(task.id(),current.id(),timeline,edges,
                    phase -> times.put(phase,System.nanoTime()));
            long stop = System.nanoTime();
            assertThat(report.integrity().trusted()).isTrue();
            assertThat(report.businessCompleteness()).isEqualTo(size!=10);
            if (size==10) {
                var prefix = PrefixAnalysis.analyze(new EvidenceGraph(task.id(),current.id(),timeline,edges),List.of());
                assertThat(prefix.firstInvalid().eventId()).isEqualTo(timeline.get(4).id());
                assertThat(prefix.steps().getLast().missingDependencies()).contains("COMPARISON_RESULT");
            }
            if (run==1) {
                long previous = start;
                var sample = new StringBuilder("TRACE_SCALE nodes="+size+" edges="+edges.size());
                for (var entry : times.entrySet()) {
                    sample.append(" ").append(entry.getKey()).append("Us=").append((entry.getValue()-previous)/1000);
                    previous=entry.getValue();
                }
                System.out.println(sample+" totalUs="+(stop-start)/1000);
            }
        }
        for (boolean enabled : List.of(false,true)) {
            var sink = io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter.create();
            try (var telemetry = new Telemetry(enabled,1,sink)) {
                var measured = new DiagnosticService(tasks,traces,verifier,reconstructor,telemetry);
                for (int run=0;run<2;run++) {
                    var times=new LinkedHashMap<String,Long>();
                    long start=System.nanoTime();
                    var actual=measured.measure(task.id(),owner,true,phase -> times.put(phase,System.nanoTime()));
                    var comparison=TrajectoryBaseline.compare(actual,baseline);
                    times.put("compare",System.nanoTime());
                    assertThat(comparison.status()).isEqualTo("AVAILABLE");
                    if (run==0) continue;
                    var line=new StringBuilder("DIAG_SCALE nodes="+size+" telemetry="+enabled);
                    long previous=start;
                    for (var entry : times.entrySet()) {
                        line.append(" ").append(entry.getKey()).append("Us=").append((entry.getValue()-previous)/1000);
                        previous=entry.getValue();
                    }
                    System.out.println(line+" totalUs="+(previous-start)/1000);
                }
            }
        }
    }
}
