-- Transaction-scoped fixture for ledger constraints only.
INSERT INTO tasks (id, user_id, original_request, domain_id)
VALUES ('00000000-0000-0000-0000-000000000001', 'buyer', 'Buy a keyboard', 'procurement-v1');

INSERT INTO user_intents (task_id, domain_id, version, intent_type, limits)
VALUES ('00000000-0000-0000-0000-000000000001', 'procurement-v1', 1, 'PURCHASE_PRODUCT',
        '{"productCategory":"MECHANICAL_KEYBOARD","currency":"CNY","maxQuantity":"1","maxBudgetMinor":"50000"}');

INSERT INTO authorizations (task_id, user_id, domain_id, version, intent_version, allowed_actions, limits, expires_at)
VALUES ('00000000-0000-0000-0000-000000000001', 'buyer', 'procurement-v1', 1, 1, ARRAY['CREATE_ORDER','PAY'],
        '{"productCategory":"MECHANICAL_KEYBOARD","currency":"CNY","maxQuantity":"1","maxBudgetMinor":"50000"}',
        now() + interval '1 hour');

INSERT INTO execution_events (id, task_id, event_no, attempt_id, authorization_version,
                              agent_id, event_type, action, status)
VALUES ('00000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000001',
        1, gen_random_uuid(), 1, 'OrderAgent', 'ORDER_CREATED', 'CREATE_ORDER', 'SUCCESS'),
       ('00000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000001',
        2, gen_random_uuid(), 1, 'PaymentAgent', 'PAYMENT_REQUESTED', 'PAY', 'PENDING');

INSERT INTO orders (task_id, authorization_version, event_id, product_id, merchant_id, quantity, amount_minor, currency)
VALUES ('00000000-0000-0000-0000-000000000001', 1, '00000000-0000-0000-0000-000000000002',
        'keyboard', 'A', 1, 48600, 'CNY');

INSERT INTO policy_decisions (task_id, event_id, action, decision, reason_code, rule_results)
SELECT '00000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000003',
       'PAY', decision, 'FIXTURE', '[]' FROM (VALUES ('ALLOW'), ('DENY')) AS outcomes(decision);
