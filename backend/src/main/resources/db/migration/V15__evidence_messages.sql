-- Widen the envelope without rewriting previously signed rows.
ALTER TABLE execution_events DROP CONSTRAINT signed_envelope;
DROP INDEX one_signed_root;
ALTER TABLE execution_events
    ADD CONSTRAINT signed_envelope CHECK (
        (schema_version IS NULL AND event_hash IS NULL AND signature IS NULL)
        OR (schema_version IS NOT NULL AND schema_version IN (1, 2, 3) AND
            num_nonnulls(root_event_id, source_type, event_hash, history_hash, key_id, signature) = 6
            AND event_hash ~ '^[0-9a-f]{64}$' AND history_hash ~ '^[0-9a-f]{64}$'
            AND (event_type = 'ROOT') = (id = root_event_id)
            AND (event_type = 'ROOT') = (authorization_version IS NULL)
            AND (event_type = 'ROOT') = (parent_event_id IS NULL))
    );

CREATE UNIQUE INDEX one_signed_root ON execution_events (task_id)
    WHERE schema_version IN (1, 2, 3) AND event_type = 'ROOT';

-- The final event identifies each atomic message group, including the returned receipt.
CREATE TABLE evidence_messages (
    task_id uuid NOT NULL,
    attempt_id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('call-intent','agent-result','call-ack','run-end')),
    event_id uuid NOT NULL,
    raw_body bytea NOT NULL CHECK (octet_length(raw_body) BETWEEN 1 AND 32768),
    response bytea NOT NULL CHECK (octet_length(response) BETWEEN 1 AND 16384),
    PRIMARY KEY (task_id,attempt_id,kind),
    UNIQUE (task_id,event_id),
    FOREIGN KEY (task_id,event_id) REFERENCES execution_events(task_id,id),
    CHECK (kind <> 'run-end' OR attempt_id=task_id)
);

-- No task FK: an invalid signature must never cause payload parsing.
CREATE TABLE evidence_rejections (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    received_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    kind text NOT NULL,
    reason text NOT NULL,
    raw_body bytea NOT NULL CHECK (octet_length(raw_body) <= 32768)
);
CREATE INDEX evidence_rejection_expiry ON evidence_rejections(received_at);
