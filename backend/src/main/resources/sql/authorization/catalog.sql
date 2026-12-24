INSERT INTO task_contracts (task_id, authorization_version, agent_id, digest)
SELECT :task, :version, agent, digest
FROM jsonb_each_text(CAST(:catalog AS jsonb)) AS pairs(agent, digest)
