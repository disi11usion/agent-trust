-- psql only. Synthetic data, rolled back at the end.
\set ON_ERROR_STOP on
BEGIN;
DO $$
BEGIN
    IF current_database() <> 'agent_trust_test' THEN
        RAISE EXCEPTION 'Expected the project test database';
    END IF;
END $$;

INSERT INTO tasks (user_id, original_request)
VALUES ('plan-fixture', 'Inspect a synthetic chain') RETURNING id AS task_id \gset

INSERT INTO execution_events (id, task_id, event_no, parent_event_id, attempt_id,
                              agent_id, event_type, action, status)
SELECT md5(:'task_id' || n::text)::uuid, :'task_id', n,
       CASE WHEN n > 1 THEN md5(:'task_id' || (n-1)::text)::uuid END,
       :'task_id', 'fixture', 'STEP', 'SEARCH', 'SUCCESS'
FROM generate_series(1, 1000) AS n;

EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, TIMING OFF)
WITH RECURSIVE upstream AS (
    SELECT id, task_id, event_no, parent_event_id, 0 AS depth
    FROM execution_events
    WHERE task_id = :'task_id' AND event_no = 15
    UNION ALL
    SELECT e.id, e.task_id, e.event_no, e.parent_event_id, u.depth + 1
    FROM upstream u
    JOIN execution_events e ON e.task_id = u.task_id AND e.id = u.parent_event_id
    WHERE e.event_no < u.event_no AND u.depth < 63
)
SELECT * FROM upstream ORDER BY event_no;
ROLLBACK;
