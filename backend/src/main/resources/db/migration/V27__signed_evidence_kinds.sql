-- Reuse the existing task/message/kind key and exact envelope bytes.
ALTER TABLE evidence_messages DROP CONSTRAINT evidence_messages_kind_check,
    ADD CONSTRAINT evidence_messages_kind_check CHECK (kind IN
    ('call-intent','agent-result','call-ack','run-end','conclusion-request','execution-receipt',
     'delegation-request','input-receipt','context-observation'));
