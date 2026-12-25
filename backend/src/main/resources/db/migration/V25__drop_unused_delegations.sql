-- Irreversible. Protocol 60 derives delegation from signed events, so this table was never written.
LOCK TABLE delegations, execution_events IN ACCESS EXCLUSIVE MODE;
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM delegations)
        OR EXISTS (SELECT 1 FROM execution_events WHERE delegation_id IS NOT NULL) THEN
        RAISE EXCEPTION 'Unexpected delegation data';
    END IF;
END $$;
-- Dropping the column also removes its foreign key and check constraint.
ALTER TABLE execution_events DROP COLUMN delegation_id;
DROP TABLE delegations;
DROP INDEX execution_events_agent_time_idx;
