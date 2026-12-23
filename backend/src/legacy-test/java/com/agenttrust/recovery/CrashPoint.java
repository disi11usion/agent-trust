package com.agenttrust.recovery;

import static com.agenttrust.evidence.Evidence.Kind.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenttrust.evidence.Evidence;
import com.agenttrust.evidence.EvidenceRepository;
import com.agenttrust.procurement.LedgerRepository;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

enum CrashPoint {
    AUTHORIZED,
    IN_TOOL,
    QUOTES_RETURNED,
    PAYMENT_VERDICT,
    BEFORE_COMMIT,
    AFTER_COMMIT,
    ORDER_BEFORE_COMMIT,
    ORDER_AFTER_COMMIT,
    DISPATCH_COMMITTED,
    RETRY_COMMITTED,
    REPLAN_COMMITTED,
    UNKNOWN_COMMITTED,
    CANCEL_COMMITTED,
    DISCARD_COMMITTED,
    FAILURE_COMMITTED;

    String scenario() {
        return switch (this) {
            case RETRY_COMMITTED -> "RETRY_A";
            case REPLAN_COMMITTED -> "OUT_OF_STOCK";
            default -> "STANDARD";
        };
    }

    boolean payment() {
        return this == PAYMENT_VERDICT || this == BEFORE_COMMIT || this == AFTER_COMMIT;
    }

    int exitCode() {
        return 70 + ordinal();
    }

    void hit(CrashPoint reached) {
        if (this == reached) Runtime.getRuntime().halt(reached.exitCode());
    }

    // Loaded explicitly in the disposable writer JVM only. Keep the real SQL and transaction manager.
    @TestConfiguration(proxyBeanMethods = false)
    static class Injection {
        @Bean
        @Primary
        EvidenceRepository crashRecorder(
                JdbcClient jdbc,
                ObjectMapper json,
                LedgerRepository ledger,
                @Value("${test.crash-point}") CrashPoint point) {
            return new EvidenceRepository(jdbc, json) {
                @Override
                public void append(Evidence event, List<Evidence.Edge> edges) {
                    super.append(event, edges);
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isTrue();
                    if (event.eventType() == REVOKE
                            || event.eventType() == FAILURE
                            || event.eventType() == RETRY
                            || event.eventType() == REPLAN
                            || event.eventType() == ACCEPT && "SearchAgent-B".equals(event.agentId())) {
                        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                            @Override
                            public void afterCommit() {
                                if (event.eventType() == RETRY) {
                                    point.hit(RETRY_COMMITTED);
                                    point.hit(UNKNOWN_COMMITTED);
                                }
                                if (event.eventType() == REVOKE) point.hit(CANCEL_COMMITTED);
                                if (event.eventType() == FAILURE
                                        && "RESULT_UNKNOWN"
                                                .equals(event.output().get("error"))
                                        && ledger.orders(event.taskId()).isEmpty()
                                        && jdbc.sql("SELECT status FROM tasks WHERE id=:task")
                                                .param("task", event.taskId())
                                                .query(String.class)
                                                .single()
                                                .equals("FAILED")) point.hit(FAILURE_COMMITTED);
                                if (event.eventType() == REPLAN) point.hit(REPLAN_COMMITTED);
                                if (event.eventType() == ACCEPT) point.hit(DISPATCH_COMMITTED);
                            }
                        });
                    }
                    if (event.eventType() == AUTHORIZE) point.hit(AUTHORIZED);
                    if (event.eventType() == RETURN && "SearchAgent-B".equals(event.agentId())) {
                        assertThat(events(event.taskId(), event.eventNo()))
                                .filteredOn(e -> e.eventType() == RETURN && "SEARCH".equals(e.action()))
                                .extracting(e -> e.output().get("merchantId"))
                                .containsExactlyElementsOf(point == RETRY_COMMITTED ? List.of("B") : List.of("A", "B"));
                        point.hit(QUOTES_RETURNED);
                    }
                    if ("CREATE_ORDER".equals(event.action()) && event.eventType() == EXEC_RESULT) {
                        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                            @Override
                            public void beforeCommit(boolean readOnly) {
                                assertThat(ledger.orders(event.taskId())).hasSize(1);
                                point.hit(ORDER_BEFORE_COMMIT);
                            }

                            @Override
                            public void afterCommit() {
                                point.hit(ORDER_AFTER_COMMIT);
                            }
                        });
                    }
                    if (!"PAY".equals(event.action())) return;
                    if (event.eventType() == VERDICT) {
                        assertThat(event.output()).containsEntry("decision", "ALLOW");
                        assertThat(ledger.payments(event.taskId())).isEmpty();
                        point.hit(PAYMENT_VERDICT);
                    }
                    if (event.eventType() == EXEC_RESULT) {
                        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                            @Override
                            public void beforeCommit(boolean readOnly) {
                                assertThat(ledger.payments(event.taskId()))
                                        .singleElement()
                                        .satisfies(row -> assertThat(row.id().toString())
                                                .isEqualTo(event.output().get("receipt")));
                                point.hit(BEFORE_COMMIT);
                            }

                            @Override
                            public void afterCommit() {
                                point.hit(AFTER_COMMIT);
                            }
                        });
                    }
                }
            };
        }
    }
}
