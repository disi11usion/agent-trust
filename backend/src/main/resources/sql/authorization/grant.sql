INSERT INTO authorizations (id, task_id, user_id, version, intent_version, allowed_actions, expires_at, domain_id, limits)
VALUES (:id, :task, :owner, :version, :revision, string_to_array(:actions, ','),
        to_timestamp(:expires / 1000.0), :profile, jsonb_build_object('grant', CAST(:grant AS text)))
