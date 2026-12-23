#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
umask 077
root="$PWD/.local"
data="$root/pgdata"
case "${1:-}" in
  stop|status) exec pg_ctl -D "$data" "$1" ;;
  start) ;;
  *) echo 'Usage: scripts/local-db.sh start|stop|status' >&2; exit 2 ;;
esac

if [ "${AGENT_TRUST_TEST_ONLY:-0}" = 1 ] && [ ! -f "$data/PG_VERSION" ]; then
  echo 'Test-only start requires the existing project cluster.' >&2
  exit 1
fi
mkdir -p "$root"
chmod 700 "$root"
if [ ! -f .env ]; then
  if [ -f "$data/PG_VERSION" ]; then
    echo 'Restore .env for the existing cluster first.' >&2
    exit 1
  fi
  (set -C; printf 'AGENT_TRUST_DB_PASSWORD=%s\n' "$(openssl rand -hex 24)" > .env)
fi
set -a
. ./.env
set +a
: "${AGENT_TRUST_DB_PASSWORD:?Set AGENT_TRUST_DB_PASSWORD in .env}"
port=${AGENT_TRUST_DB_PORT:-55432}
case "$port" in *[!0-9]*) echo 'Invalid database port' >&2; exit 2 ;; esac

if [ ! -f "$data/PG_VERSION" ]; then
  initdb -D "$data" -U postgres -E UTF8 --locale=C --auth-local=trust --auth-host=scram-sha-256
fi
if ! pg_ctl -D "$data" status >/dev/null; then
  # Without a locale, macOS PostgreSQL aborts at startup. The cluster itself was created with --locale=C.
  LC_ALL="${LC_ALL:-C}" pg_ctl -D "$data" -l "$root/postgres.log" -o "-h 127.0.0.1 -k '$root' -p $port" -w start
fi
if [ "${AGENT_TRUST_TEST_ONLY:-0}" = 1 ]; then
  PGPASSWORD="$AGENT_TRUST_DB_PASSWORD" exec psql -X -P pager=off -h 127.0.0.1 -p "$port" -U agent_trust -d agent_trust_test -c 'SELECT current_database(), current_user, version()'
fi
PGHOST="$root" PGPORT="$port" ./scripts/init-db.sh
PGPASSWORD="$AGENT_TRUST_DB_PASSWORD" psql -X -P pager=off -h 127.0.0.1 -p "$port" -U agent_trust -d agent_trust -c 'SELECT current_database(), current_user, version()'
