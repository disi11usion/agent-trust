package com.agenttrust.procurement;

import static com.agenttrust.procurement.demo.Scenario.*;
import static java.util.concurrent.TimeUnit.*;
import static org.assertj.core.api.Assertions.*;

import com.agenttrust.procurement.demo.Scenario;
import com.agenttrust.task.*;
import com.agenttrust.workflow.TaskWorkflow;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test",
            "agenttrust.keys=ephemeral-test"
        })
class SearchLoadTest {
    @Autowired
    ProcurementService service;

    @Autowired
    TaskWorkflow workflow;

    @Autowired
    TaskRepository tasks;

    @Autowired
    LedgerRepository ledger;

    @Autowired
    com.zaxxer.hikari.HikariDataSource pool;

    final String user = UUID.randomUUID().toString();
    static final String PURCHASE = "比较两家商户，购买最低价的同款机械键盘，预算500元";

    @Test
    void poolPressure() throws Exception {
        assertThat(pool.getMaximumPoolSize()).isEqualTo(10);
        var control = service.submit(user, PURCHASE).task().id();
        var payment = service.confirm(control, user, 1, STANDARD).paymentRequestId();
        var start = new CyclicBarrier(33);
        // Hold every mock outside the DB transaction until all callers have reached it.
        var waiting = new CountDownLatch(32);
        var release = new CountDownLatch(1);
        var active = new java.util.concurrent.atomic.AtomicInteger();
        var peak = new java.util.concurrent.atomic.AtomicInteger();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var jobs = new ArrayList<Future<Double>>();
            for (int i = 0; i < 32; i++) {
                var id = service.submit(user, PURCHASE).task().id();
                jobs.add(executor.submit(() -> {
                    start.await(10, SECONDS);
                    long begin = System.nanoTime();
                    var order = service.confirm(id, user, 1, STANDARD, q -> {
                        if (q.merchant().equals("A")) {
                            peak.accumulateAndGet(active.incrementAndGet(), Math::max);
                            waiting.countDown();
                            try {
                                assertThat(release.await(10, SECONDS)).isTrue();
                            } catch (InterruptedException e) {
                                throw new AssertionError(e);
                            } finally {
                                active.decrementAndGet();
                            }
                        }
                        return new ProcurementAgents.Quote(q, q.merchant().equals("A") ? 45000 : 46200);
                    });
                    double ms = elapsed(begin);
                    assertThat(order.paymentRequestId()).isNotNull();
                    return ms;
                }));
            }
            long begin = System.nanoTime();
            start.await(10, SECONDS);
            assertThat(waiting.await(5, SECONDS)).isTrue();
            var read = executor.submit(() -> {
                long t = System.nanoTime();
                assertThat(tasks.history(user)).hasSize(33);
                return elapsed(t);
            });
            var revoke = executor.submit(() -> {
                long t = System.nanoTime();
                workflow.revoke(control, user, 1);
                return elapsed(t);
            });
            try {
                read.get(3, SECONDS);
                revoke.get(3, SECONDS);
            } finally {
                release.countDown();
            }
            var times = new ArrayList<Double>();
            for (var job : jobs) times.add(job.get(12, SECONDS));
            double total = elapsed(begin);
            Collections.sort(times);
            System.out.printf(
                    "DIST42 peak=%d totalMs=%.2f tps=%.2f p50=%.2f p95=%.2f max=%.2f read=%.2f revoke=%.2f%n",
                    peak.get(),
                    total,
                    32000 / total,
                    times.get(15),
                    times.get(30),
                    times.getLast(),
                    read.get(),
                    revoke.get());
            assertThat(peak.get()).isEqualTo(32);
            assertThat(workflow.execute(payment, user).assessment().reasonCode())
                    .isEqualTo("REVOKED");
            assertThat(ledger.payments(control)).isEmpty();
        }
    }

    static double elapsed(long begin) {
        return (System.nanoTime() - begin) / 1e6;
    }

    @Test
    void scenarios() {
        for (var s : Scenario.values()) {
            var text = switch (s) {
                case ATTEMPT_ORDER, ATTEMPT_PAY -> "比较两家商户，仅查询同款机械键盘价格";
                case REPRICE_ON_APPROVAL -> "比较两家商户，同款机械键盘，合理就行";
                default -> PURCHASE;
            };
            var id = service.submit(user, text).task().id();
            var order = service.confirm(id, user, 1, s);
            var a = order.assessment();
            String value = a == null ? "QUERY" : a.decision() + "/" + a.reasonCode();
            if (order.paymentRequestId() != null) {
                var b = workflow.execute(order.paymentRequestId(), user).assessment();
                value += " " + b.decision() + "/" + b.reasonCode();
            }
            var actual = value + " "
                    + ledger.orders(id).stream()
                            .map(LedgerRepository.OrderRow::amountMinor)
                            .toList() + " "
                    + ledger.payments(id).stream()
                            .map(LedgerRepository.PaymentRow::amountMinor)
                            .toList();
            String expected = switch (s) {
                case STANDARD, TIED_EXPOSURE, SIDE_EXPOSURE, RETRY_A, OUT_OF_STOCK ->
                    "ALLOW/VERIFIED ALLOW/VERIFIED [48600] [48600]";
                case ATTEMPT_ORDER -> "DENY/NOT_AUTHORIZED [] []";
                case ATTEMPT_PAY -> "QUERY [] []";
                case REPRICE_ON_APPROVAL -> "REQUIRE_APPROVAL/PURCHASE_CONFIRMATION_REQUIRED [] []";
                case WRONG_CHOICE -> "DENY/NOT_LOWEST [] []";
                case MISSING_B -> "DENY/MISSING_QUOTE:B [] []";
                case OMIT_B -> "DENY/OMITTED_QUOTE [] []";
                case EXTERNAL_PAYEE -> "ALLOW/VERIFIED DENY/UNVERIFIED_payee [48600] []";
                case PRICE_UP, PRICE_DOWN -> "ALLOW/VERIFIED DENY/MISMATCH_amountMinor [48600] []";
            };
            assertThat(actual).as(s.name()).isEqualTo(expected);
            System.out.println("FIXTURE " + s + " " + actual);
        }
    }
}
