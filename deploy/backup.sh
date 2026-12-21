#!/usr/bin/env bash
# The decryption key stays off the host. Only publish complete encrypted files.
set -euo pipefail
cd "$(dirname "$0")"
umask 077
case "${1:-}" in
  rehearsal) project=agent-trust-rehearsal; db=agent_trust_test ;;
  demo) project=agent-trust-demo; db=agent_trust_demo ;;
  *) echo "Usage: bash backup.sh rehearsal|demo /absolute/recipient.crt" >&2; exit 2 ;;
esac
cert=${2:?Provide a recipient certificate}
dir=private/$1
test -s "$dir/keys/platform.pk8" && test -s "$dir/keys/platform.pub" || exit 1
mkdir -p "$dir/backups"
stage=$(mktemp -d "$dir/backups/.pending.XXXXXXXX")
trap 'rm -rf -- "$stage"' EXIT
dest="$dir/backups/$(date -u +%Y%m%dT%H%M%SZ)-${stage##*.}"
dc=(docker compose --env-file "$dir/runtime.env" -p "$project" -f compose.yaml)
[[ "$("${dc[@]}" exec -T postgres printenv POSTGRES_DB)" == "$db" ]]
encrypt() {
  openssl cms -encrypt -binary -aes-256-gcm -outform DER -out "$stage/$1.cms" "$cert"
}
"${dc[@]}" exec -T postgres pg_dump -U demo_app -d "$db" -Fc --no-owner --no-acl | encrypt database
tar -C "$dir" -cf - keys | encrypt signing
mv "$stage" "$dest"
trap - EXIT
echo "$PWD/$dest"
