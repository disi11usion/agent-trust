INSERT INTO user_intents (task_id, version, intent_type, domain_id, limits)
VALUES (:task, :revision, 'DECLARED', :profile, jsonb_build_object('digest', CAST(:digest AS text)))
