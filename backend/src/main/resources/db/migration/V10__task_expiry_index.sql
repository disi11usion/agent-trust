-- Find the oldest expired tasks without scanning every owner's history.
CREATE INDEX tasks_expiry_idx ON tasks (created_at, id);
