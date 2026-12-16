-- Widen the envelope without rewriting previously signed rows.
ALTER TABLE execution_events DROP CONSTRAINT signed_envelope;
DROP INDEX one_signed_root;
ALTER TABLE execution_events
    ADD CONSTRAINT signed_envelope CHECK (
        (schema_version IS NULL AND event_hash IS NULL AND signature IS NULL)
        OR (schema_version IS NOT NULL AND schema_version IN (1, 2) AND
            num_nonnulls(root_event_id, source_type, event_hash, history_hash, key_id, signature) = 6
            AND event_hash ~ '^[0-9a-f]{64}$' AND history_hash ~ '^[0-9a-f]{64}$'
            AND (event_type = 'ROOT') = (id = root_event_id)
            AND (event_type = 'ROOT') = (authorization_version IS NULL)
            AND (event_type = 'ROOT') = (parent_event_id IS NULL))
    );

CREATE UNIQUE INDEX one_signed_root ON execution_events (task_id)
    WHERE schema_version IN (1, 2) AND event_type = 'ROOT';
