SELECT t.task_id, t.authorization_version, t.agent_id, t.digest, c.contract,
       CASE WHEN t.frozen_manifest IS NULL THEN c.first_body END AS first_body, t.frozen_manifest
FROM task_contracts t
JOIN agent_contracts c USING (agent_id, digest)
WHERE t.task_id IN (:tasks)
