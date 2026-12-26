-- Legacy authorizations bind only the contract digest and use the original registration.
ALTER TABLE task_contracts ADD COLUMN frozen_manifest bytea
    CHECK (octet_length(frozen_manifest) BETWEEN 1 AND 32768);
