SELECT e.task_id, e.id, e.event_no, e.parent_event_id, e.attempt_id, e.authorization_version,
       e.agent_id, e.event_type, e.action, e.source_type, e.input_summary, e.output_summary,
       (extract(epoch FROM e.occurred_at) * 1000)::bigint AS millis,
       e.schema_version, e.status, e.event_hash, e.history_hash, e.key_id, e.signature,
       e.root_event_id, e.signed_reply,
       p.envelope, p.mandate_id AS permit_id, p.request_id AS permit_target,
       m.kind, m.raw_body, m.response, m.attempt_id AS message_key,
       c.raw_body AS client_raw, c.message_id AS client_message, c.kind AS client_kind,
       d.raw_body AS declaration, d.digest AS declared, d.version AS revision
FROM execution_events e
LEFT JOIN task_mandates p ON p.task_id = e.task_id AND p.event_id = e.id
LEFT JOIN evidence_messages m ON m.task_id = e.task_id AND m.event_id = e.id
LEFT JOIN task_declarations d ON d.task_id = e.task_id AND d.event_id = e.id
LEFT JOIN client_messages c ON c.task_id = e.task_id AND c.event_id = e.id
WHERE e.task_id IN (:tasks)
ORDER BY e.task_id, e.event_no
