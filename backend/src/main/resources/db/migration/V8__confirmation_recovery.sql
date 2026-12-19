-- The claim references only the durable ROOT. Completion belongs to the business transaction.
CREATE TABLE confirmation_runs (
    task_id uuid PRIMARY KEY,
    root_event_id uuid NOT NULL,
    fingerprint text NOT NULL CHECK (fingerprint ~ '^[0-9a-f]{64}$'),
    key_id text NOT NULL CHECK (key_id ~ '^[0-9a-f]{64}$'),
    signature text NOT NULL CHECK (btrim(signature) <> ''),
    event_id uuid,
    follow_up uuid,
    result_key text,
    result_signature text,
    FOREIGN KEY (task_id, root_event_id) REFERENCES execution_events(task_id, id),
    FOREIGN KEY (task_id, event_id) REFERENCES execution_events(task_id, id),
    FOREIGN KEY (task_id, follow_up) REFERENCES execution_events(task_id, id),
    CHECK ((event_id IS NULL AND follow_up IS NULL AND result_key IS NULL AND result_signature IS NULL)
        OR (event_id IS NOT NULL AND event_id <> root_event_id AND result_key IS NOT NULL
            AND result_key ~ '^[0-9a-f]{64}$' AND result_signature IS NOT NULL AND btrim(result_signature) <> ''))
);
