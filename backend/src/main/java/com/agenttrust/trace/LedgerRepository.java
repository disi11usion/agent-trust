package com.agenttrust.trace;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class LedgerRepository {
    private final JdbcClient jdbc;

    LedgerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record Command(
            UUID taskId,
            UUID eventId,
            int version,
            String productId,
            String merchantId,
            long amountMinor,
            String currency,
            int quantity,
            String requestHash) {}

    record OrderRow(
            UUID id,
            UUID eventId,
            int authorizationVersion,
            String productId,
            String merchantId,
            long amountMinor,
            String currency,
            int quantity) {}

    record PaymentRow(
            UUID id,
            UUID orderId,
            UUID decisionId,
            String idempotencyKey,
            String merchantId,
            long amountMinor,
            String currency) {}

    List<OrderRow> orders(UUID task) {
        return jdbc.sql("""
                SELECT id,event_id,authorization_version,product_id,merchant_id,amount_minor,currency,quantity
                FROM orders WHERE task_id=:task ORDER BY authorization_version
                """).param("task", task).query(OrderRow.class).list();
    }

    List<PaymentRow> payments(UUID task) {
        return jdbc.sql("""
                SELECT id,order_id,decision_id,idempotency_key,merchant_id,amount_minor,currency
                FROM mock_payments WHERE task_id=:task
                """).param("task", task).query(PaymentRow.class).list();
    }

    UUID order(Command command) {
        return jdbc.sql("""
                INSERT INTO orders(task_id,authorization_version,event_id,product_id,merchant_id,amount_minor,currency,quantity)
                VALUES (:taskId,:version,:eventId,:productId,:merchantId,:amountMinor,:currency,:quantity) RETURNING id
                """).paramSource(command).query(UUID.class).single();
    }

    private Map<String, Object> parameters(Command command, UUID order) {
        return Map.of(
                "order",
                order,
                "taskId",
                command.taskId(),
                "version",
                command.version(),
                "productId",
                command.productId(),
                "merchantId",
                command.merchantId(),
                "amountMinor",
                command.amountMinor(),
                "currency",
                command.currency(),
                "quantity",
                command.quantity(),
                "requestHash",
                command.requestHash());
    }

    boolean matchesOrder(Command command, UUID order) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM orders WHERE id=:order AND task_id=:taskId AND
                    authorization_version=:version AND product_id=:productId AND merchant_id=:merchantId
                    AND amount_minor=:amountMinor AND currency=:currency AND quantity=:quantity)
                """)
                .params(parameters(command, order))
                .query(Boolean.class)
                .single();
    }

    UUID pay(Command command, UUID order, UUID decision) {
        return jdbc.sql("""
                INSERT INTO mock_payments(task_id,order_id,decision_id,idempotency_key,merchant_id,amount_minor,currency)
                VALUES (:taskId,:order,:decision,:requestHash,:merchantId,:amountMinor,:currency) RETURNING id
                """)
                .params(parameters(command, order))
                .param("decision", decision)
                .query(UUID.class)
                .single();
    }
}
