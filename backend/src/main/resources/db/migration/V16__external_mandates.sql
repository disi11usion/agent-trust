-- Bind old and new message groups to the version of their signed terminal event.
ALTER TABLE evidence_messages ADD COLUMN authorization_version integer;
UPDATE evidence_messages m SET authorization_version=e.authorization_version
FROM execution_events e WHERE (m.task_id,m.event_id)=(e.task_id,e.id);
ALTER TABLE evidence_messages
    ALTER COLUMN authorization_version SET NOT NULL,
    DROP CONSTRAINT evidence_messages_pkey,
    ADD PRIMARY KEY (task_id,authorization_version,attempt_id,kind),
    ADD FOREIGN KEY (task_id,event_id,authorization_version)
        REFERENCES execution_events(task_id,id,authorization_version);
-- RUN_END retains attempt_id=task_id. Ordinary attempt identifiers cannot move between grants.
CREATE UNIQUE INDEX one_message_per_attempt ON evidence_messages(task_id,attempt_id,kind)
    WHERE kind <> 'run-end';

CREATE TABLE procurement_mandates (
    task_id uuid NOT NULL,
    authorization_version integer NOT NULL CHECK (authorization_version IN (1,2)),
    event_id uuid NOT NULL,
    mandate_id uuid NOT NULL UNIQUE,
    envelope bytea NOT NULL CHECK (octet_length(envelope) BETWEEN 1 AND 8192),
    PRIMARY KEY (task_id,authorization_version),
    FOREIGN KEY (task_id,event_id,authorization_version)
        REFERENCES execution_events(task_id,id,authorization_version)
);
