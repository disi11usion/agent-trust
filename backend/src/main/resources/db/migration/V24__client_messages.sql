CREATE TABLE client_messages (
    message_id uuid PRIMARY KEY,
    task_id uuid NOT NULL,
    event_id uuid NOT NULL UNIQUE,
    kind text NOT NULL CHECK (kind IN ('task-request','mandate-renewal',
        'grant-confirmation','execution-confirmation','grant-revocation')),
    raw_body bytea NOT NULL CHECK (octet_length(raw_body) BETWEEN 1 AND 32768),
    FOREIGN KEY (task_id, event_id) REFERENCES execution_events (task_id, id) ON DELETE CASCADE
);
CREATE INDEX client_messages_task ON client_messages (task_id, event_id);
