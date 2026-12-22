-- Bind only to the committed ROOT. Caller and authorization may roll back.
CREATE TABLE rejected_attempts (
    task_id uuid NOT NULL,
    root_event_id uuid NOT NULL,
    attempt_id uuid NOT NULL,
    caller_event_id uuid,
    caller_event_hash text CHECK (caller_event_hash ~ '^[0-9a-f]{64}$'),
    agent_id varchar(96) NOT NULL,
    action varchar(64) NOT NULL,
    authorization_id uuid,
    authorization_version integer CHECK (authorization_version > 0),
    authorization_digest text CHECK (authorization_digest ~ '^[0-9a-f]{64}$'),
    request_digest text NOT NULL CHECK (request_digest ~ '^[0-9a-f]{64}$'),
    reason_code varchar(48) NOT NULL CHECK (reason_code IN ('ACTION_OUTSIDE_AUTHORIZATION',
        'ROLE_ACTION_MISMATCH','INVALID_DELEGATION','INVALID_INVOCATION_CONTEXT')),
    occurred_at timestamptz NOT NULL,
    schema_version integer NOT NULL CHECK (schema_version = 1),
    key_id text NOT NULL CHECK (key_id ~ '^[0-9a-f]{64}$'),
    signature varchar(88) NOT NULL CHECK (length(signature) = 88),
    PRIMARY KEY (task_id, attempt_id),
    FOREIGN KEY (task_id, root_event_id) REFERENCES execution_events(task_id, id),
    CHECK ((caller_event_id IS NULL) = (caller_event_hash IS NULL)),
    CHECK (num_nonnulls(authorization_id, authorization_version, authorization_digest) IN (0,3))
);
