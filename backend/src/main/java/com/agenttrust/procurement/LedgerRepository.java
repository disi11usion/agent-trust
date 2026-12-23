package com.agenttrust.procurement;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class LedgerRepository {
    private final JdbcClient jdbc;

    public LedgerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record OrderRow(
            UUID id,
            UUID eventId,
            int authorizationVersion,
            String productId,
            String merchantId,
            long amountMinor,
            String currency,
            int quantity) {}

    public record PaymentRow(
            UUID id,
            UUID orderId,
            UUID decisionId,
            String idempotencyKey,
            String merchantId,
            long amountMinor,
            String currency) {}

    public List<OrderRow> orders(UUID task) {
        return jdbc.sql("""
                SELECT id,event_id,authorization_version,product_id,merchant_id,amount_minor,currency,quantity
                FROM orders WHERE task_id=:task ORDER BY authorization_version
                """).param("task", task).query(OrderRow.class).list();
    }

    public List<PaymentRow> payments(UUID task) {
        return jdbc.sql("""
                SELECT id,order_id,decision_id,idempotency_key,merchant_id,amount_minor,currency
                FROM mock_payments WHERE task_id=:task
                """).param("task", task).query(PaymentRow.class).list();
    }
}
