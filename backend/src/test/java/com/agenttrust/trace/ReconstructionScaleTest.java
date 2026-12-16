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

    @ParameterizedTest
    @ValueSource(ints={10,50,100,500,1000})
    void reconstructsSignedPrefix(int size) {
        String owner = UUID.randomUUID().toString();
        var intent = new Intent(Intent.Type.PURCHASE_PRODUCT,"A,B",50000L);
        var task = tasks.create(owner,"Synthetic comparison",intent);
        var recorder = new EvidenceRecorder(store,keys,task.id(),List.of());
        recorder.root(owner,task.originalRequest());
        var auth = recorder.authorize(tasks.authorize(task,1,intent),intent,null);
        Evidence current;
        if (size==10) {
            var planner = recorder.accept("PlannerAgent","PLAN",auth);
            var plan = recorder.step(Evidence.Kind.DECISION,planner,Map.of(),Evidence.Source.AGENT_GENERATED);
            recorder.accept("SearchAgent-A","SEARCH",plan);
            var order = recorder.accept("OrderAgent","CREATE_ORDER",plan);
            current = recorder.step(Evidence.Kind.EXEC_REQ,order,Map.of(),Evidence.Source.AGENT_GENERATED);
        } else {
            for (int i=20;i<size;i+=2) recorder.accept("PlannerAgent","PLAN",auth);
            current = new ProcurementRuntime(recorder).proposeOrder(auth,ProcurementRuntime.Inputs.STANDARD);
        }
        assertThat(current.eventNo()).isEqualTo(size);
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
    }
}
