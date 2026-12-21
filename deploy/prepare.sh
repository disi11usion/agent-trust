#!/bin/sh
# Run once per environment as the non-root deploy user. Refuse to replace keys.
set -eu
cd "$(dirname "$0")"
umask 077
[ "$(id -u)" != 0 ] || { echo "Use a non-root deploy user" >&2; exit 1; }
case "${1:-}" in
  rehearsal) db=agent_trust_test ;;
  demo) db=agent_trust_demo ;;
  *) echo "Usage: sh prepare.sh rehearsal|demo" >&2; exit 2 ;;
esac
dir=private/$1
mkdir -p private
mkdir "$dir" || { echo "Already initialized. Restore missing files from backup." >&2; exit 1; }
mkdir "$dir/keys"
openssl genpkey -algorithm ED25519 -outform DER -out "$dir/keys/platform.pk8"
openssl pkey -inform DER -in "$dir/keys/platform.pk8" -pubout -outform DER -out "$dir/keys/platform.pub"
admin=$(openssl rand -hex 32)
password=$(openssl rand -hex 32)
cat > "$dir/runtime.env" <<EOF
DEMO_DATABASE=$db
DEMO_ADMIN_PASSWORD=$admin
DEMO_PASSWORD=$password
DEMO_KEYS=./$dir/keys
DEMO_UID=$(id -u)
DEMO_GID=$(id -g)
DEMO_HOST=localhost
DEMO_ORIGIN=https://localhost:8443
DEMO_BIND=127.0.0.1
DEMO_HTTP=8088
DEMO_HTTPS=8443
EOF
echo "Created $dir (loopback only)"
