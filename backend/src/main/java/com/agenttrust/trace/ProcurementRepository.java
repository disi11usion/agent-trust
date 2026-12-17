package com.agenttrust.trace;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Repository
class ProcurementRepository {
    private final JdbcClient jdbc;
    private final ObjectMapper json;

    ProcurementRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    record Task(UUID id, String userId, String originalRequest, TaskStatus status) {}

    record Target(UUID taskId, long eventNo) {}

    record Grant(
            UUID id,
            UUID taskId,
            String userId,
            int version,
            int intentVersion,
            String actions,
            Long maximumBudget,
            String currency,
            int quantity,
            int executions,
            Instant confirmed,
            Instant expires,
            Instant revoked) {
        Map<String, String> snapshot(Intent intent, Evidence candidate) {
            var values = new HashMap<>(Map.ofEntries(
                    Map.entry("user", userId),
                    Map.entry("actions", actions),
                    Map.entry("currency", currency),
                    Map.entry("quantity", Integer.toString(quantity)),
                    Map.entry("executions", Integer.toString(executions)),
                    Map.entry("intentVersion", Integer.toString(intentVersion)),
                    Map.entry("required", intent.required()),
                    Map.entry("productId", "KB-1"),
                    Map.entry("selection", "LOWEST_TOTAL"),
                    Map.entry("confirmed", confirmed.toString()),
                    Map.entry("expires", expires.toString())));
            if (maximumBudget != null) values.put("maximumBudget", maximumBudget.toString());
            if (intent.type() != Intent.Type.PURCHASE_PRODUCT)
                values.put("intentType", intent.type().name());
            if (candidate != null) values.put("approvedRequestHash", candidate.requestHash());
            return values;
        }
    }

    Task create(String user, String request, Intent intent) {
        Task task = jdbc.sql("""
                INSERT INTO tasks(user_id, original_request, status)
                VALUES (:user,:request,'PENDING_CONFIRMATION') RETURNING id,user_id,original_request,status
                """)
                .param("user", user)
                .param("request", request)
                .query(Task.class)
                .single();
        appendIntent(task.id(), 1, intent);
        return task;
    }

    void appendIntent(UUID task, int version, Intent intent) {
        jdbc.sql("""
                INSERT INTO user_intents(task_id,version,intent_type,product_category,max_budget_minor,currency,max_quantity)
                VALUES (:task,:version,:type,'MECHANICAL_KEYBOARD',:budget,'CNY',1)
                """)
                .param("task", task)
                .param("version", version)
                .param("type", intent.type().name())
                .param("budget", intent.maximumBudget())
                .update();
    }

    boolean matchesIntent(UUID task, int version, Intent intent) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM user_intents WHERE task_id=:task AND version=:version
                    AND intent_type=:type AND product_category='MECHANICAL_KEYBOARD' AND currency='CNY'
                    AND max_quantity=1 AND max_budget_minor IS NOT DISTINCT FROM :budget)
                """)
                .param("task", task)
                .param("version", version)
                .param("type", intent.type().name())
                .param("budget", intent.maximumBudget())
                .query(Boolean.class)
                .single();
    }

    boolean fresh(Instant submitted) {
        return jdbc.sql("SELECT clock_timestamp() < :submitted + interval '1 hour'")
                .param("submitted", submitted.atOffset(ZoneOffset.UTC))
                .query(Boolean.class)
                .single();
    }

    record TaskSummary(UUID id, String originalRequest, TaskStatus status, boolean paid) {}

    List<TaskSummary> history(String user) {
        return jdbc.sql("""
                SELECT t.id,t.original_request,t.status,EXISTS (
                    SELECT 1 FROM mock_payments p WHERE p.task_id=t.id
                ) AS paid
                FROM tasks t WHERE t.user_id=:user ORDER BY t.created_at DESC LIMIT 100
                """).param("user", user).query(TaskSummary.class).list();
    }

    Task owned(UUID task, String user) {
        return jdbc.sql("""
                SELECT id,user_id,original_request,status FROM tasks WHERE id=:task AND user_id=:user
                """)
                .param("task", task)
                .param("user", user)
                .query(Task.class)
                .optional()
                .orElseThrow(this::missing);
    }

    Task lock(UUID task, String user) {
        return jdbc.sql("""
                SELECT id,user_id,original_request,status FROM tasks WHERE id=:task AND user_id=:user FOR UPDATE
                """)
                .param("task", task)
                .param("user", user)
                .query(Task.class)
                .optional()
                .orElseThrow(this::missing);
    }

    Target target(UUID event, String user) {
        return jdbc.sql("""
                SELECT e.task_id,e.event_no FROM execution_events e JOIN tasks t ON t.id=e.task_id
                WHERE e.id=:event AND t.user_id=:user AND e.event_type='EXEC_REQ' AND e.schema_version IN (1,2)
                """)
                .param("event", event)
                .param("user", user)
                .query(Target.class)
                .optional()
                .orElseThrow(this::missing);
    }

    private ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    Grant authorize(Task task, int version, Intent intent) {
        jdbc.sql("""
                INSERT INTO authorizations(task_id,user_id,version,intent_version,allowed_actions,
                                           max_budget_minor,currency,max_quantity,confirmed_at,expires_at)
                SELECT :task,:user,:version,:version,string_to_array(:actions,','),:budget,'CNY',1,
                       confirmed,confirmed+interval '1 hour' FROM (SELECT clock_timestamp() AS confirmed) t
                """)
                .param("task", task.id())
                .param("user", task.userId())
                .param("version", version)
                .param("actions", String.join(",", intent.actions()))
                .param("budget", intent.maximumBudget())
                .update();
        return grant(task.id(), version);
    }

    Grant grant(UUID task, int version) {
        return jdbc.sql("""
                SELECT id,task_id,user_id,version,intent_version,array_to_string(allowed_actions,',') AS actions,
                       max_budget_minor AS maximum_budget,currency,max_quantity AS quantity,max_executions AS executions,
                       confirmed_at AS confirmed,expires_at AS expires,revoked_at AS revoked
                FROM authorizations WHERE task_id=:task AND version=:version
                """)
                .param("task", task)
                .param("version", version)
                .query(Grant.class)
                .single();
    }

    boolean active(UUID task, int version) {
        return jdbc.sql("""
                SELECT revoked_at IS NULL AND expires_at>clock_timestamp() AND version=:version
                FROM authorizations WHERE task_id=:task ORDER BY version DESC LIMIT 1
                """)
                .param("task", task)
                .param("version", version)
                .query(Boolean.class)
                .single();
    }

    boolean live(UUID task, int version) {
        // Evaluate expiry only after acquiring the authorization lock.
        int latest = jdbc.sql("""
                SELECT version FROM authorizations WHERE task_id=:task ORDER BY version DESC LIMIT 1 FOR UPDATE
                """).param("task", task).query(Integer.class).single();
        return latest == version && active(task, version);
    }

    boolean revoke(UUID task, int version) {
        return jdbc.sql("""
                UPDATE authorizations SET revoked_at=clock_timestamp() WHERE task_id=:task AND version=:version AND revoked_at IS NULL
                """).param("task", task).param("version", version).update() == 1;
    }

    void transition(Task task, TaskStatus status) {
        int changed = jdbc.sql("""
                UPDATE tasks SET status=:status, updated_at=clock_timestamp() WHERE id=:task AND status=:old
                """)
                .param("task", task.id())
                .param("status", status.name())
                .param("old", task.status().name())
                .update();
        if (changed != 1) throw new IllegalStateException("Concurrent transition");
    }

    UUID decide(Evidence event, Assessment result) {
        return jdbc.sql("""
                INSERT INTO policy_decisions(task_id,event_id,action,decision,reason_code,
                                             first_deviation_event_id,rule_results,request_hash)
                VALUES (:task,:event,:action,:decision,:reason,:deviation,CAST(:rules AS jsonb),:hash) RETURNING id
                """)
                .param("task", event.taskId())
                .param("event", event.id())
                .param("action", event.action())
                .param("decision", result.decision().name())
                .param("reason", result.reasonCode())
                .param("deviation", result.firstDeviation())
                .param("rules", json.writeValueAsString(result.findings()))
                .param("hash", event.requestHash())
                .query(UUID.class)
                .single();
    }

    record Decision(
            UUID id,
            UUID eventId,
            String action,
            Verdict decision,
            String reasonCode,
            UUID firstDeviationEventId,
            String requestHash) {}

    List<Decision> decisions(UUID task) {
        return jdbc.sql("""
                SELECT id,event_id,action,decision,reason_code,first_deviation_event_id,request_hash
                FROM policy_decisions WHERE task_id=:task ORDER BY created_at
                """).param("task", task).query(Decision.class).list();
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
