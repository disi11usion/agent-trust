package com.agenttrust.procurement;

import static com.agenttrust.procurement.demo.Scenario.*;
import static java.util.concurrent.TimeUnit.*;
import static org.assertj.core.api.Assertions.*;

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
class ApprovalRoundTest {
    @Autowired
    ProcurementService service;

    @Autowired
    PurchaseConfirmation confirmation;

    @Autowired
    com.agenttrust.trace.TraceService traces;

    @Autowired
    TaskWorkflow workflow;

    @Autowired
    LedgerRepository ledger;

    @Autowired
    TaskRepository tasks;

    @Autowired
    org.springframework.jdbc.core.simple.JdbcClient jdbc;

    @Autowired
    com.zaxxer.hikari.HikariDataSource dataSource;

    final String user = UUID.randomUUID().toString();

    @Test
    void cancelDuringReplacementSearch() throws Exception {
        var id = service.submit(user, "比较三家商户，同款机械键盘，合理就行").task().id();
        var held = service.confirm(id, user, 1, STANDARD);
        var hash = traces.review(held.eventId(), user).report().requestHash();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor();
                var tool = new DelayedCatalog(DelayedCatalog.Mode.DELAY)) {
            var job = executor.submit(() -> confirmation.approve(id, user, 2, held.eventId(), hash, tool));
            tool.awaitSearch();
            assertThat(dataSource.getHikariPoolMXBean().getActiveConnections()).isZero();
            assertThat(tasks.owned(id, user).status()).isEqualTo(TaskStatus.AUTHORIZED);
            workflow.revoke(id, user, 2);
            tool.release.countDown();
            assertThatThrownBy(() -> job.get(5, SECONDS)).cause().hasMessageContaining("REVOKED");
            assertThat(ledger.orders(id)).isEmpty();
            assertThat(ledger.payments(id)).isEmpty();
        }
    }

    @Test
    void recoverApprovalOnceWithOriginalHash() {
        var id = service.submit(user, "比较两家商户，同款机械键盘，合理就行").task().id();
        var held = service.confirm(id, user, 1, STANDARD);
        var hash = traces.review(held.eventId(), user).report().requestHash();
        assertThatThrownBy(() -> confirmation.approve(id, user, 2, held.eventId(), hash, q -> {
                    throw new AssertionError("lost");
                }))
                .hasMessage("lost");
        assertThatThrownBy(() -> service.approve(id, user, 2, held.eventId(), hash))
                .hasMessageContaining("IN_FLIGHT");
        assertThat(jdbc.sql(
                                "UPDATE confirmation_runs SET lease_expires_at=clock_timestamp() WHERE task_id=:id AND approval_lease")
                        .param("id", id)
                        .update())
                .isOne();
        assertThatThrownBy(() -> service.approve(id, user, 2, held.eventId(), "bad"))
                .hasMessageContaining("409");
        assertThat(service.approve(id, user, 2, held.eventId(), hash).paymentRequestId())
                .isNotNull();
        assertThat(ledger.orders(id)).hasSize(1);
        assertThat(ledger.payments(id)).isEmpty();
        assertThat(service.confirm(id, user, 1, STANDARD).eventId()).isEqualTo(held.eventId());
    }
}
