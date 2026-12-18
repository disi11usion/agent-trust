-- Only the ROOT is committed when the independent writer runs. Neither the task
-- lock nor the pending grant, delegation and ACCEPT rows can be dependencies.
CREATE TABLE call_starts (
    task_id uuid NOT NULL,
    root_event_id uuid NOT NULL,
    call_key text NOT NULL CHECK (call_key ~ '^[0-9a-f]{64}$'),
    attempt_id uuid NOT NULL,
    start_event_id uuid NOT NULL,
    start_kind text NOT NULL CHECK (start_kind IN ('ACCEPT', 'RETRY')),
    authorization_version integer NOT NULL CHECK (authorization_version > 0),
    agent_id text NOT NULL CHECK (btrim(agent_id) <> ''),
    action text NOT NULL CHECK (btrim(action) <> ''),
    started_at timestamptz NOT NULL,
    event_hash text NOT NULL CHECK (event_hash ~ '^[0-9a-f]{64}$'),
    schema_version integer NOT NULL CHECK (schema_version = 1),
    key_id text NOT NULL CHECK (key_id ~ '^[0-9a-f]{64}$'),
    signature text NOT NULL CHECK (btrim(signature) <> ''),
    PRIMARY KEY (task_id, attempt_id),
    UNIQUE (task_id, start_event_id),
    FOREIGN KEY (task_id, root_event_id) REFERENCES execution_events(task_id, id),
    CHECK (start_event_id <> root_event_id)
);
