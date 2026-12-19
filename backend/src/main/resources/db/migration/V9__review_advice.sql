-- Untrusted review suggestions have no references from grants, evidence or gateway decisions.
CREATE TABLE review_advice (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id uuid NOT NULL,
    event_id uuid NOT NULL,
    snapshot text NOT NULL CHECK (snapshot ~ '^[0-9a-f]{64}$'),
    provider text NOT NULL CHECK (provider = 'LOCAL_MOCK'),
    status text NOT NULL CHECK (status IN ('SUGGESTED','INVALID','TIMEOUT','UNAVAILABLE')),
    focus text NOT NULL CHECK (focus IN ('INPUTS','LINEAGE','FAILURE','DECISION')),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (task_id, event_id) REFERENCES execution_events(task_id,id)
);
CREATE INDEX review_advice_event_idx ON review_advice(task_id,event_id);
