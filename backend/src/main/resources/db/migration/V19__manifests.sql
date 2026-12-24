CREATE TABLE agent_contracts(
 digest text PRIMARY KEY CHECK(digest ~ '^[a-f0-9]{64}$'),
 agent_id text NOT NULL,
 contract bytea NOT NULL CHECK(octet_length(contract) BETWEEN 1 AND 16384),
 first_body bytea NOT NULL CHECK(octet_length(first_body) BETWEEN 1 AND 32768),
 UNIQUE(agent_id,digest)
);
CREATE TABLE agent_manifests(
 agent_id text PRIMARY KEY,
 digest text NOT NULL,
 raw_body bytea NOT NULL CHECK(octet_length(raw_body) BETWEEN 1 AND 32768),
 issued_at timestamptz NOT NULL,
 expires_at timestamptz NOT NULL CHECK(expires_at>issued_at AND expires_at<=issued_at+interval '10 minutes'),
 FOREIGN KEY(agent_id,digest) REFERENCES agent_contracts(agent_id,digest)
);
