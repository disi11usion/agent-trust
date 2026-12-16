-- Existing V1 rows remain unsigned. Verification never upgrades them implicitly.
ALTER TABLE execution_events
    ADD COLUMN root_event_id uuid,
    ADD COLUMN source_type text,
    ADD COLUMN schema_version integer,
    ADD COLUMN event_hash text,
    ADD COLUMN history_hash text,
    ADD COLUMN key_id text,
    ADD COLUMN signature text,
    ADD FOREIGN KEY (task_id, root_event_id) REFERENCES execution_events(task_id, id),
    ADD CONSTRAINT signed_envelope CHECK (
        (schema_version IS NULL AND event_hash IS NULL AND signature IS NULL)
        OR (schema_version IS NOT NULL AND schema_version = 1 AND
            num_nonnulls(root_event_id, source_type, event_hash, history_hash, key_id, signature) = 6
            AND event_hash ~ '^[0-9a-f]{64}$' AND history_hash ~ '^[0-9a-f]{64}$'
            AND (event_type = 'ROOT') = (id = root_event_id)
            AND (event_type = 'ROOT') = (authorization_version IS NULL)
            AND (event_type = 'ROOT') = (parent_event_id IS NULL))
    );

CREATE UNIQUE INDEX one_signed_root ON execution_events (task_id)
    WHERE schema_version = 1 AND event_type = 'ROOT';

CREATE TABLE execution_event_dependencies (
    task_id uuid NOT NULL,
    event_id uuid NOT NULL,
    upstream_id uuid NOT NULL,
    kind text NOT NULL CHECK (kind IN ('INVOCATION','AUTHORIZATION','DATA','DECISION','RETRY_OF','REPLAN_OF')),
    PRIMARY KEY (task_id, event_id, kind, upstream_id),
    FOREIGN KEY (task_id, event_id) REFERENCES execution_events(task_id, id),
    FOREIGN KEY (task_id, upstream_id) REFERENCES execution_events(task_id, id),
    CHECK (event_id <> upstream_id)
);
CREATE INDEX dependencies_downstream_idx ON execution_event_dependencies (task_id, upstream_id);

CREATE FUNCTION validate_evidence_edge() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM execution_events child
        JOIN execution_events parent ON parent.task_id = child.task_id
        WHERE child.task_id = NEW.task_id AND child.id = NEW.event_id AND parent.id = NEW.upstream_id
          AND child.root_event_id = parent.root_event_id
          AND parent.event_no < child.event_no
          AND (child.authorization_version = parent.authorization_version
               OR (child.event_type = 'AUTHORIZE' AND parent.event_type = 'ROOT'))
          AND (NEW.kind <> 'INVOCATION' OR child.parent_event_id = NEW.upstream_id)
    ) THEN
        RAISE EXCEPTION 'Invalid evidence dependency' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER validate_evidence_edge BEFORE INSERT OR UPDATE ON execution_event_dependencies
    FOR EACH ROW EXECUTE FUNCTION validate_evidence_edge();

CREATE INDEX task_owner_history_idx ON tasks (user_id, created_at DESC);
ALTER TABLE policy_decisions ADD COLUMN request_hash text;
CREATE UNIQUE INDEX one_decision_per_request ON policy_decisions(task_id, event_id)
    WHERE request_hash IS NOT NULL;
