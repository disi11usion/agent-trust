-- Preserve the v57 rows and their original signed bytes. New payment confirmations
-- name a specific request and can repeat after an earlier mandate expires.
ALTER TABLE procurement_mandates
    DROP CONSTRAINT procurement_mandates_pkey,
    ADD CONSTRAINT procurement_mandates_pkey PRIMARY KEY(task_id,authorization_version,mandate_id),
    ADD COLUMN payment_request_id uuid,
    ADD FOREIGN KEY (task_id,payment_request_id,authorization_version)
        REFERENCES execution_events(task_id,id,authorization_version),
    ADD UNIQUE(task_id,event_id);
CREATE UNIQUE INDEX one_initial_mandate ON procurement_mandates(task_id,authorization_version)
    WHERE payment_request_id IS NULL;

ALTER TABLE evidence_messages
    DROP CONSTRAINT evidence_messages_check,
    ADD COLUMN mandate_id uuid,
    ADD FOREIGN KEY(task_id,authorization_version,mandate_id)
        REFERENCES procurement_mandates(task_id,authorization_version,mandate_id),
    ADD CHECK(kind <> 'run-end' OR attempt_id=coalesce(mandate_id,task_id));
