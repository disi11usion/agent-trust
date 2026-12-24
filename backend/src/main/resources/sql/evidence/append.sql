INSERT INTO execution_events (
    id, task_id, event_no, root_event_id, parent_event_id, attempt_id, authorization_version,
    agent_id, event_type, action, input_summary, output_summary, status, occurred_at, source_type,
    schema_version, event_hash, history_hash, key_id, signature, signed_reply
) VALUES (
    :id, :task, :n, :root, :parent, :attempt, :v,
    :agent, :type, :action, CAST(:input AS jsonb), CAST(:output AS jsonb), 'RECORDED',
    to_timestamp(:at / 1000.0), :source, 4, :hash, :head, :key, :sig, :reply
)
