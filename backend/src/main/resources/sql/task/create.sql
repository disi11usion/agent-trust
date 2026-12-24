INSERT INTO tasks (id, user_id, original_request, status, domain_id)
VALUES (:id, :owner, :request, 'PENDING_CONFIRMATION', :profile)
