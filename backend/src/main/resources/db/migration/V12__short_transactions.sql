ALTER TABLE confirmation_runs
    ADD COLUMN lease_owner uuid,
    ADD COLUMN lease_expires_at timestamptz,
    ADD CHECK ((lease_owner IS NULL) = (lease_expires_at IS NULL)),
    ADD CHECK (lease_owner IS NULL OR event_id IS NULL);

-- Coordination only. Signed attempts and their inputs remain in execution_events.
CREATE TABLE tool_dispatches (
    task_id uuid NOT NULL,
    attempt_id uuid NOT NULL,
    start_event_id uuid NOT NULL,
    authorization_version integer NOT NULL CHECK (authorization_version > 0),
    agent_id text NOT NULL CHECK (btrim(agent_id) <> ''),
    request_digest text NOT NULL CHECK (request_digest ~ '^[0-9a-f]{64}$'),
    deadline_at timestamptz NOT NULL,
    status text NOT NULL CHECK (status IN ('PENDING','COMPLETED','FAILED','UNKNOWN','CANCELLED')),
    finished_at timestamptz,
    discarded_digest text CHECK (discarded_digest ~ '^[0-9a-f]{64}$'),
    discarded_at timestamptz,
    discard_reason text,
    PRIMARY KEY (task_id, attempt_id),
    UNIQUE (task_id, start_event_id),
    FOREIGN KEY (task_id, start_event_id, authorization_version)
        REFERENCES execution_events(task_id, id, authorization_version),
    CHECK ((status = 'PENDING') = (finished_at IS NULL)),
    CHECK (num_nonnulls(discarded_digest, discarded_at, discard_reason) IN (0,3)),
    CHECK (discard_reason IS NULL OR (status = 'CANCELLED' AND discard_reason = 'REVOKED'))
);
