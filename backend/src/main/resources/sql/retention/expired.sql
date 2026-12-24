SELECT id FROM tasks
WHERE created_at < now() - interval '24 hours'
ORDER BY created_at, id
LIMIT 100 FOR UPDATE SKIP LOCKED
