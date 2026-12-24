INSERT INTO evidence_salts (task_id, event_id, field, salt)
SELECT :task, :event, field, decode(encoded, 'base64')
FROM jsonb_each_text(CAST(:salts AS jsonb)) AS pairs(field, encoded)
