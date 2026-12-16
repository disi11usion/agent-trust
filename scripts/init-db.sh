#!/bin/sh
set -eu
: "${AGENT_TRUST_DB_PASSWORD:?Missing project database password}"
if [ "${PGHOST:-}" != "$PWD/.local" ] && [ -z "${PGDATA:-}" ]; then
  echo "Run via local-db.sh or the PostgreSQL container entrypoint." >&2
  exit 1
fi
# Run only against the project cluster via its private Unix socket.
psql -X -v ON_ERROR_STOP=1 -d postgres -U postgres <<'SQL'
\getenv password AGENT_TRUST_DB_PASSWORD
SELECT format('CREATE ROLE agent_trust LOGIN PASSWORD %L', :'password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'agent_trust') \gexec
SELECT format('CREATE DATABASE %I OWNER agent_trust', name)
FROM (VALUES ('agent_trust'), ('agent_trust_test')) AS db(name)
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = name) \gexec
SQL
