SELECT a.task_id, a.id, a.version, a.user_id, a.intent_version, a.allowed_actions,
       a.revoked_at IS NOT NULL AS revoked, a.limits,
       (extract(epoch FROM a.expires_at) * 1000)::bigint AS expiry,
       i.limits ->> 'digest' AS declaration
FROM authorizations a
JOIN user_intents i ON i.task_id = a.task_id AND i.version = a.intent_version
WHERE a.task_id IN (:tasks)
ORDER BY a.task_id, a.version
