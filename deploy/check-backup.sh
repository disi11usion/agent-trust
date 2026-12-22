#!/usr/bin/env bash
# Round-trip an encrypted rehearsal backup into a transient, network-isolated cluster.
set -euo pipefail
cd "$(dirname "$0")"
python3 -B -c 'from rehearse import connect; connect()'
cd private/dist46
umask 077
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
openssl req -x509 -newkey rsa:3072 -nodes -days 1 -subj /CN=LocalRehearsal \
  -keyout "$tmp/key" -out "$tmp/cert" 2>"$tmp/generate.log"
backup=$(bash backup.sh rehearsal "$tmp/cert")
cleanup() {
  rm -rf -- "$tmp"
  if [[ "$backup" == "$PWD/private/rehearsal/backups/"* ]]; then
    rm -f -- "$backup/database.cms" "$backup/signing.cms" "$backup/merchant.cms"
    rmdir "$backup"
  fi
}
trap cleanup EXIT
decrypt() {
  openssl cms -decrypt -binary -inform DER -in "$backup/$1.cms" -recip "$tmp/cert" -inkey "$tmp/key"
}
decrypt signing | tar -xf - -C "$tmp"
cmp "$tmp/keys/platform.pub" private/rehearsal/keys/platform.pub
cmp "$tmp/keys/platform.pk8" private/rehearsal/keys/platform.pk8
decrypt merchant | tar -xf - -C "$tmp"
for item in roles pins reader journal; do
  diff -qr "$tmp/$item" "private/rehearsal/$item"
done
test -s "$tmp/journal/calls.jsonl"
query='SELECT count(*), count(signature) FROM execution_events'
source_count=$(docker compose --env-file private/rehearsal/runtime.env -p agent-trust-dist46 \
  -f compose.yaml exec -T postgres psql -XAt -U demo_app -d agent_trust_test -c "$query")
[[ "$source_count" != "0|0" ]]
restored=$(decrypt database | docker run --rm -i --network none --user postgres --read-only --memory 768m \
  --tmpfs /tmp:rw,mode=1777 "$(docker compose --env-file private/rehearsal/runtime.env \
  -p agent-trust-dist46 -f compose.yaml images -q postgres)" bash -euc '
    initdb -A trust -D /tmp/check-db >/dev/null
    pg_ctl -D /tmp/check-db -o "-k /tmp -c listen_addresses=" -l /tmp/pg.log -w start >/dev/null
    createdb -h /tmp agent_trust_test
    pg_restore -h /tmp --no-owner --no-acl --exit-on-error -d agent_trust_test
    psql -h /tmp -XAt -d agent_trust_test -c "$1"
  ' -- "$query")
[[ "$restored" == "$source_count" ]]
echo "PASS encrypted platform, roles, pins, merchant journal and database restore; events|signed = $restored"
