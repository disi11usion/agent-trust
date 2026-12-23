-- Irreversible. Never classify a task from its free-form request.
CREATE TEMP TABLE retired_tasks ON COMMIT DROP AS
SELECT t.id FROM tasks t WHERE t.domain_id <> 'agent-trust-60'
AND NOT EXISTS (SELECT 1 FROM execution_events e WHERE e.task_id=t.id
 AND e.event_type='ROOT' AND e.schema_version=4 AND e.input_summary->>'protocolVersion'='60');

-- V60 has no rows in the retired ledgers. Reject unexpected mixed data.
DO $$
DECLARE relation_name text; unexpected boolean;
BEGIN
 FOREACH relation_name IN ARRAY ARRAY['review_advice','mock_payments','meeting_bookings','orders',
 'policy_decisions','settlement_conflicts','settlement_executions','settlement_conclusions',
 'agent_exchanges','tool_dispatches','confirmation_runs','rejected_attempts','call_starts','execution_event_dependencies']
 LOOP
 EXECUTE format('SELECT EXISTS(SELECT 1 FROM %I WHERE task_id NOT IN (SELECT id FROM retired_tasks))',relation_name) INTO unexpected;
 IF unexpected THEN RAISE EXCEPTION 'Unexpected retained evidence in %',relation_name; END IF;
 END LOOP;
END $$;
DROP TABLE review_advice, mock_payments, meeting_bookings, orders, policy_decisions,
 settlement_conflicts, settlement_executions, settlement_conclusions, agent_exchanges,
 tool_dispatches, confirmation_runs, rejected_attempts, call_starts, execution_event_dependencies;
DROP FUNCTION validate_evidence_edge();
DELETE FROM evidence_messages WHERE task_id IN (SELECT id FROM retired_tasks);
DELETE FROM procurement_mandates WHERE task_id IN (SELECT id FROM retired_tasks);
DELETE FROM evidence_salts WHERE task_id IN (SELECT id FROM retired_tasks);
DELETE FROM task_declarations WHERE task_id IN (SELECT id FROM retired_tasks);
DELETE FROM task_contracts WHERE task_id IN (SELECT id FROM retired_tasks);
DELETE FROM execution_events WHERE task_id IN (SELECT id FROM retired_tasks);
DELETE FROM delegations WHERE task_id IN (SELECT id FROM retired_tasks);
DELETE FROM authorizations WHERE task_id IN (SELECT id FROM retired_tasks);
DELETE FROM user_intents WHERE task_id IN (SELECT id FROM retired_tasks);
DELETE FROM tasks WHERE id IN (SELECT id FROM retired_tasks);
DROP VIEW task_mandates;
ALTER TABLE procurement_mandates RENAME TO task_mandates;
ALTER TABLE task_mandates RENAME COLUMN payment_request_id TO request_id;
ALTER TABLE tasks ADD CONSTRAINT current_profile CHECK(domain_id='agent-trust-60');
ALTER TABLE authorizations DROP CONSTRAINT procurement_authorization,
 DROP CONSTRAINT scheduling_authorization, DROP COLUMN max_executions;
ALTER TABLE user_intents DROP CONSTRAINT procurement_intent, DROP CONSTRAINT scheduling_intent;
ALTER TABLE execution_events DROP COLUMN trace_id,DROP COLUMN span_id,DROP COLUMN parent_span_id,
 DROP COLUMN duration_ms,DROP COLUMN error_code,
 ALTER COLUMN schema_version SET NOT NULL, ADD CHECK(schema_version=4),
 ALTER COLUMN signed_reply SET NOT NULL;
