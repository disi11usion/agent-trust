#!/bin/sh
# Never initialize a cluster or fall back to the development database.
set -eu
cd "$(dirname "$0")/../.."
root="$PWD/.local"
data="$root/pgdata"
test -f "$data/PG_VERSION" && test -f .env || exit 1
. ./.env
port=${AGENT_TRUST_DB_PORT:-55432}
case "$port" in *[!0-9]*) exit 2 ;; esac
if ! pg_ctl -D "$data" status >/dev/null; then
  LC_ALL=C pg_ctl -D "$data" -l "$root/postgres.log" -o "-h 127.0.0.1 -k '$root' -p $port" -w start
fi
PGPASSWORD="${AGENT_TRUST_DB_PASSWORD:?}" exec psql -X -P pager=off -h 127.0.0.1 -p "$port" -U agent_trust -d agent_trust_test -c 'SELECT current_database(), current_user, version()'
