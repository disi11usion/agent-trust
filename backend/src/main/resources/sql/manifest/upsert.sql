INSERT INTO agent_manifests (agent_id, digest, raw_body, issued_at, expires_at)
VALUES (:agent, :digest, :raw, to_timestamp(:issued / 1000.0), to_timestamp(:expires / 1000.0))
ON CONFLICT (agent_id) DO UPDATE
SET digest = excluded.digest, raw_body = excluded.raw_body,
    issued_at = excluded.issued_at, expires_at = excluded.expires_at
