-- Approval borrows the coordination columns without replacing the signed first outcome.
ALTER TABLE confirmation_runs
    DROP CONSTRAINT confirmation_runs_check2,
    ADD COLUMN approval_lease boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT confirmation_lease_stage CHECK (
        (lease_owner IS NULL AND NOT approval_lease)
        OR (lease_owner IS NOT NULL AND approval_lease = (event_id IS NOT NULL))
    );
