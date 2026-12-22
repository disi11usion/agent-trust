package com.agenttrust.trace;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static com.agenttrust.evidence.Evidence.Source.*;
import static com.agenttrust.procurement.demo.Scenario.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.evidence.*;
import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.scheduling.*;
import com.agenttrust.shared.Telemetry;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.server.ResponseStatusException;

class ForwardTraceTest extends TraceTestSupport {
    @Autowired
    ForwardTrace forward;

    @Autowired
    SchedulingService scheduling;

    @Autowired
    Telemetry telemetry;

    @ParameterizedTest
    @EnumSource(Scenario.class)
    void matchesEveryReverseReport(Scenario scenario) {
        var text = switch (scenario) {
            case ATTEMPT_ORDER, ATTEMPT_PAY -> "比较三家商户，仅查询同款机械键盘价格";
            case REPRICE_ON_APPROVAL -> "比较三家商户，同款机械键盘，合理就行";
            default -> PURCHASE;
        };
        var order = run(text, scenario);
        if (order.paymentRequestId() != null) workflow.execute(order.paymentRequestId(), user);
        compare(order.taskId());
    }

    void compare(UUID task) {
        var before = traces.history(task, user);
        var orders = ledger.orders(task);
        var paid = ledger.payments(task);
        var booked = jdbc.sql("SELECT count(*) FROM meeting_bookings WHERE task_id=:id")
                .param("id", task)
                .query(Integer.class);
        int bookings = booked.single();
        var reverse = before.events().stream()
                .filter(e -> e.eventType() == EXEC_REQ)
                .flatMap(e -> traces.review(e.id(), user).report().riskSignals().stream())
                .toList();
        for (var e : before.events()) {
            if (e.eventType() != INGEST) continue;
            if (e.sourceType() != EXTERNAL_UNTRUSTED) {
                missing(() -> forward.requests(task, user, e.id()));
                continue;
            }
            var hits = forward.requests(task, user, e.id()).requests();
            assertThat(hits).extracting(ForwardTrace.Hit::requestId).doesNotHaveDuplicates();
            assertThat(hits).allMatch(hit -> hit.authorizationVersion() == e.authorizationVersion());
            assertThat(hits.stream().flatMap(hit -> hit.signals().stream()).toList())
                    .isEqualTo(reverse.stream()
                            .filter(s -> s.sourceEventId().equals(e.id()))
                            .toList());
        }
        assertThat(traces.history(task, user)).isEqualTo(before);
        assertThat(ledger.orders(task)).isEqualTo(orders);
        assertThat(ledger.payments(task)).isEqualTo(paid);
        assertThat(booked.single()).isEqualTo(bookings);
    }

    @Test
    void replacedGrantDoesNotCarryExposure() {
        var first = run("比较三家商户，同款机械键盘，合理就行", TIED_EXPOSURE);
        var report = traces.review(first.eventId(), user).report();
        service.approve(first.taskId(), user, 2, first.eventId(), report.requestHash());
        compare(first.taskId());
        assertThat(forward.requests(
                                first.taskId(),
                                user,
                                report.riskSignals().getFirst().sourceEventId())
                        .requests())
                .extracting(ForwardTrace.Hit::requestId)
                .containsExactly(first.eventId());
    }

    @Test
    void schedulingSupportsExplicitDependenciesAndOrdinaryCalendarsStayOut() {
        var text = "为ann,bob预约一个30分钟会议";
        var normal = scheduling.submit(user, text).task().id();
        scheduling.confirm(normal, user, 1, "STANDARD");
        compare(normal);
        var task = scheduling.submit(user, text).task().id();
        var c = workflow.confirm(task, user, 1, SchedulingDomain.ID);
        var w = c.writer();
        var start = w.accept("SchedulerAgent", "SCHEDULE", c.authorization());
        var input = w.step(INGEST, start, Map.of("text", "external"), EXTERNAL_UNTRUSTED);
        var decision = w.step(
                DECISION,
                start,
                Map.of("attendees", "ann,bob", "durationMinutes", "30", "start", "11:00", "end", "11:30"),
                AGENT_GENERATED,
                new EvidenceRecorder.Ref(Evidence.Relation.DATA, input));
        var result = w.step(
                RETURN,
                decision,
                decision.output(),
                DERIVED,
                new EvidenceRecorder.Ref(Evidence.Relation.DATA, decision));
        new SchedulingAgents(w, telemetry, 1000).propose(result);
        compare(task);
        assertThat(forward.requests(task, user, input.id())
                        .requests()
                        .getFirst()
                        .signals()
                        .getFirst()
                        .level())
                .isEqualTo(RiskSignal.Level.DEPENDENCY);
    }

    @Test
    void invalidSuffixNeverReturnsPartialSuccess() {
        var a = run(TIED_EXPOSURE);
        var b = run(EXTERNAL_PAYEE);
        var input = traces.review(a.eventId(), user)
                .report()
                .riskSignals()
                .getFirst()
                .sourceEventId();
        missing(() -> forward.requests(b.taskId(), user, input));
        missing(() -> forward.requests(a.taskId(), "other", input));
        missing(() -> forward.requests(a.taskId(), user, UUID.randomUUID()));
        assertThat(forward.requests(a.taskId(), user, input).requests()).hasSize(2);
        jdbc.sql("UPDATE execution_events SET signature='broken' WHERE id=:id")
                .param("id", a.paymentRequestId())
                .update();
        assertThatThrownBy(() -> forward.requests(a.taskId(), user, input))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(422));
    }

    private void missing(Runnable read) {
        assertThatThrownBy(read::run)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(404));
    }
}
