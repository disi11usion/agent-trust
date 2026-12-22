#!/usr/bin/env bash
# The decryption key stays off the host. Only publish complete encrypted files.
set -euo pipefail
cd "$(dirname "$0")"
umask 077
case "${1:-}" in
  rehearsal) project=agent-trust-dist46; db=agent_trust_test ;;
  demo) project=agent-trust-demo; db=agent_trust_demo ;;
  *) echo "Usage: bash backup.sh rehearsal|demo /absolute/recipient.crt" >&2; exit 2 ;;
esac
cert=${2:?Provide a recipient certificate}
dir=private/$1
test -s "$dir/keys/platform.pk8" && test -s "$dir/keys/platform.pub" || exit 1
mkdir -p "$dir/backups"
dc=(docker compose --env-file "$dir/runtime.env" -p "$project" -f compose.yaml)
[[ "$("${dc[@]}" exec -T postgres printenv POSTGRES_DB)" == "$db" ]]
stage=$(mktemp -d "$dir/backups/.pending.XXXXXXXX")
dest="$dir/backups/$(date -u +%Y%m%dT%H%M%SZ)-${stage##*.}"
drained=0
cleanup() {
  if [[ "$drained" == 1 ]]; then
    "${dc[@]}" up -d --no-recreate --wait --wait-timeout 150 merchant api edge >&2
  fi
  rm -rf -- "$stage"
}
trap cleanup EXIT
# Drain clients and writers before sampling the database and the independent journal.
[[ "$("${dc[@]}" ps --status running --services | wc -l | tr -d ' ')" == 14 ]]
drained=1
"${dc[@]}" stop edge api >&2
"${dc[@]}" stop merchant >&2
encrypt() {
  openssl cms -encrypt -binary -aes-256-gcm -outform DER -out "$stage/$1.cms" "$cert"
}
"${dc[@]}" exec -T postgres pg_dump -U demo_app -d "$db" -Fc --no-owner --no-acl | encrypt database
# Only the public cert is on the host. Capture a consistent journal after the database dump.
tar -C "$dir" -cf - keys roles pins reader | encrypt signing
tar -C "$dir" -cf - journal | encrypt merchant
"${dc[@]}" up -d --no-recreate --wait --wait-timeout 150 merchant api edge >&2
drained=0
mv "$stage" "$dest"
trap - EXIT
echo "$PWD/$dest"
