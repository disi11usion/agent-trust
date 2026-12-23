package com.agenttrust.trace;

import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.gateway.Verdict;
import com.agenttrust.procurement.ProcurementService;
import com.agenttrust.shared.Telemetry;
import com.agenttrust.workflow.TaskWorkflow;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=ephemeral-test"
        })
@Import(ObservabilityIsolationTest.Config.class)
@Transactional
class ObservabilityIsolationTest {
    static final class Broken implements SpanExporter {
        final AtomicInteger calls = new AtomicInteger();

        public CompletableResultCode export(Collection<SpanData> data) {
            calls.incrementAndGet();
            return CompletableResultCode.ofFailure();
        }

        public CompletableResultCode flush() {
            return CompletableResultCode.ofSuccess();
        }

        public CompletableResultCode shutdown() {
            return CompletableResultCode.ofSuccess();
        }
    }

    @TestConfiguration
    static class Config {
        @Bean
        InMemorySpanExporter memory() {
            return InMemorySpanExporter.create();
        }

        @Bean
        Broken broken() {
            return new Broken();
        }

        @Bean
        @Primary
        Telemetry observed(InMemorySpanExporter memory, Broken broken) {
            return new Telemetry(true, 1, SpanExporter.composite(memory, broken));
        }
    }

    @Autowired
    Telemetry telemetry;

    @Autowired
    InMemorySpanExporter memory;

    @Autowired
    Broken broken;

    @Autowired
    ProcurementService service;

    @Autowired
    TaskWorkflow workflow;

    @Autowired
    TraceService traces;

    @Test
    void failedExportPreservesDecisionsAndSiblingContexts() {
        var user = UUID.randomUUID().toString();
        String text = "比较三家商户，购买最低价的同款机械键盘，预算500元";
        var task = service.submit(user, text).task();
        var request = service.confirm(task.id(), user, 1, STANDARD);
        var receipt = workflow.execute(request.paymentRequestId(), user).receipt();
        assertThat(receipt).isNotNull();
        assertThat(workflow.execute(request.paymentRequestId(), user).receipt()).isEqualTo(receipt);
        assertThat(traces.review(request.paymentRequestId(), user).execution().resource())
                .isEqualTo(receipt.toString());
        var denied = service.confirm(service.submit(user, text).task().id(), user, 1, WRONG_CHOICE);
        assertThat(denied.assessment().decision()).isEqualTo(Verdict.DENY);
        telemetry.flush().join(5, TimeUnit.SECONDS);
        assertThat(broken.calls.get()).isPositive();
        var spans = memory.getFinishedSpanItems();
        assertThat(spans).allSatisfy(span -> {
            assertThat(span.getAttributes().asMap().keySet())
                    .allMatch(key -> Set.of(
                                    "agenttrust.mock",
                                    "gen_ai.operation.name",
                                    "gen_ai.agent.name",
                                    "gen_ai.agent.invocation.root",
                                    "gen_ai.tool.name")
                            .contains(key.getKey()));
            assertThat(span.getAttributes().toString()).doesNotContain(user, text, "48600");
            assertThat(span.getStatus().getStatusCode().name()).isNotEqualTo("ERROR");
        });
        var workflows = spans.stream()
                .filter(s -> s.getName().equals(Telemetry.WORKFLOW))
                .toList();
        assertThat(workflows).hasSize(2);
        for (var workflow : workflows) {
            var search = spans.stream()
                    .filter(s -> s.getName().equals("agenttrust.parallel_search")
                            && s.getParentSpanId().equals(workflow.getSpanId()))
                    .findFirst()
                    .orElseThrow();
            var tools = spans.stream()
                    .filter(s -> s.getName().equals(Telemetry.TOOL + "catalog_search")
                            && s.getParentSpanId().equals(search.getSpanId()))
                    .toList();
            assertThat(tools).hasSize(3).allMatch(s -> s.getTraceId().equals(workflow.getTraceId()));
            assertThat(tools).extracting(SpanData::getSpanId).doesNotHaveDuplicates();
        }
        assertThat(Span.current().getSpanContext().isValid()).isFalse();
    }

    @Test
    void toolSpansCarryTheirOwnToolName() throws Exception {
        var memory = InMemorySpanExporter.create();
        try (var local = new Telemetry(true, 1, memory)) {
            assertThat(local.tool("calendar_freebusy", () -> "free").call()).isEqualTo("free");
            local.flush().join(5, TimeUnit.SECONDS);
            assertThat(memory.getFinishedSpanItems())
                    .extracting(SpanData::getName)
                    .containsExactly("execute_tool calendar_freebusy");
        }
    }

    @Test
    void unavailableContextNeverRepeatsAnOperation() {
        var count = new AtomicInteger();
        assertThat(Telemetry.scoped(
                        () -> {
                            throw new IllegalStateException();
                        },
                        count::incrementAndGet))
                .isOne();
        assertThat(Telemetry.scoped(
                        () -> () -> {
                            throw new IllegalStateException();
                        },
                        count::incrementAndGet))
                .isEqualTo(2);
        var memory = InMemorySpanExporter.create();
        try (var silent = new Telemetry(true, 0, memory)) {
            assertThat(silent.observe(Telemetry.WORKFLOW, count::incrementAndGet))
                    .isEqualTo(3);
            silent.flush().join(5, TimeUnit.SECONDS);
            assertThat(memory.getFinishedSpanItems()).isEmpty();
        }
    }
}
