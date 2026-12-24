-- PostgreSQL keeps generated constraint names when a table or column is renamed.
-- Select the actual names: server versions can truncate long foreign key identifiers differently.
DO $$
DECLARE old_name text; new_name text;
BEGIN
    FOR old_name IN
        SELECT conname FROM pg_constraint
        WHERE conrelid='task_mandates'::regclass AND starts_with(conname, 'procurement_mandates_')
    LOOP
        new_name := CASE
            WHEN starts_with(old_name, 'procurement_mandates_task_id_payment_request_id_') THEN 'task_mandates_request_fk'
            WHEN starts_with(old_name, 'procurement_mandates_task_id_event_id_authorization_') THEN 'task_mandates_event_fk'
            ELSE replace(old_name, 'procurement_mandates_', 'task_mandates_')
        END;
        EXECUTE format('ALTER TABLE task_mandates RENAME CONSTRAINT %I TO %I', old_name, new_name);
    END LOOP;
END $$;
