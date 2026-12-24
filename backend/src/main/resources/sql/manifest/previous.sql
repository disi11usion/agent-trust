SELECT raw_body, (extract(epoch FROM issued_at) * 1000)::bigint AS issued
FROM agent_manifests WHERE agent_id = :agent
