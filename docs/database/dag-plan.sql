-- Use after the signed integration tests. Read-only; no production tables are modified.
\set ON_ERROR_STOP on
BEGIN READ ONLY;
DO $$
BEGIN
  IF current_database() <> 'agent_trust_test' THEN
    RAISE EXCEPTION 'Expected agent_trust_test';
  END IF;
END $$;
SELECT task_id AS task, event_no AS boundary FROM execution_events
WHERE event_type='EXEC_REQ' AND action='PAY' AND schema_version=1
ORDER BY occurred_at DESC LIMIT 1 \gset
EXPLAIN (ANALYZE, BUFFERS, TIMING OFF, COSTS OFF)
SELECT e.*,a.id FROM execution_events e
LEFT JOIN authorizations a ON a.task_id=e.task_id AND a.version=e.authorization_version
WHERE e.task_id=:'task' AND e.event_no<=:boundary ORDER BY e.event_no LIMIT 1025;
EXPLAIN (ANALYZE, BUFFERS, TIMING OFF, COSTS OFF)
SELECT d.event_id,d.upstream_id,d.kind FROM execution_event_dependencies d
JOIN execution_events e ON e.task_id=d.task_id AND e.id=d.event_id
WHERE d.task_id=:'task' AND e.event_no<=:boundary
ORDER BY d.event_id,d.kind,d.upstream_id LIMIT 4097;
ROLLBACK;
