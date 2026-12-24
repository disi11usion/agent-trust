SELECT id, original_request
FROM tasks
WHERE user_id = :owner AND domain_id = :profile
ORDER BY created_at DESC
LIMIT 100
