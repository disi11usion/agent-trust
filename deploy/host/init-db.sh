#!/bin/sh
set -eu
case "$POSTGRES_DB" in agent_trust_demo|agent_trust_test) ;; *) exit 1 ;; esac
psql -X -v ON_ERROR_STOP=1 -U postgres -d "$POSTGRES_DB" <<'SQL'
\getenv password DEMO_PASSWORD
CREATE ROLE demo_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'password';
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO demo_app;
SQL
