SELECT m.agent_id, m.digest, m.raw_body, c.contract
FROM agent_manifests m JOIN agent_contracts c USING (agent_id, digest)
ORDER BY m.agent_id
