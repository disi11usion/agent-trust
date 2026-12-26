INSERT INTO task_contracts (task_id, authorization_version, agent_id, digest, frozen_manifest)
SELECT :task, :version, agent, digest, decode(CAST(:proofs AS jsonb) ->> agent, 'base64')
FROM jsonb_each_text(CAST(:catalog AS jsonb)) AS pairs(agent, digest)
