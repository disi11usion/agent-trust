#!/bin/sh
# Run once per environment as the non-root deploy user. Refuse to replace keys.
set -eu
cd "$(dirname "$0")"
umask 077
[ "$(id -u)" != 0 ] || { echo "Use a non-root deploy user" >&2; exit 1; }
case "$1" in
  rehearsal) db=agent_trust_test; host=localhost; origin=https://localhost:8443; trace=trace.localhost; trace_origin=https://trace.localhost:8443 ;;
  demo) db=agent_trust_demo; host=agenttrust.qifanwu.me; origin=https://$host; trace=agenttrust-trace.qifanwu.me; trace_origin=https://$trace ;;
  *) exit 2 ;;
esac
dir=private/$1
prepare_apps() {
  for target in client query business.pk8 business.der; do
    [ ! -e "$dir/$target" ] && [ ! -L "$dir/$target" ] || { echo "Restore existing app identities" >&2; exit 1; }
  done
  mkdir "$dir/client" "$dir/query"
  mkdir -p "$dir/client/BusinessApp/keys"
  openssl genpkey -algorithm ED25519 -outform DER -out "$dir/business.pk8"
  openssl pkey -inform DER -in "$dir/business.pk8" -pubout -outform DER -out "$dir/business.der"
  digest=$(openssl dgst -sha256 -r "$dir/business.der" | cut -d ' ' -f 1)
  mv "$dir/business.der" "$dir/client/BusinessApp/keys/$digest.pub"
  openssl rand -hex 32 > "$dir/query/business"
  openssl rand -hex 32 > "$dir/query/trace"
}

if [ "${2:-}" = --apps-only ]; then
  [ ! -L private ] && [ ! -L "$dir" ] && [ -s "$dir/keys/platform.pub" ] || exit 1
  grep -qx "DEMO_DATABASE=$db" "$dir/runtime.env"
  prepare_apps
  exit 0
fi
[ "$#" = 1 ] || exit 2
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
DEMO_HOST=$host
DEMO_ORIGIN=$origin
DEMO_TRACE_HOST=$trace
DEMO_TRACE_ORIGIN=$trace_origin
EOF
if [ "$1" = rehearsal ]; then
  printf 'DEMO_BIND=127.0.0.1\nDEMO_HTTP=8088\nDEMO_HTTPS=8443\n' >> "$dir/runtime.env"
  mkdir "$dir/edge"
fi
mkdir "$dir/agents" "$dir/contracts"
cat > "$dir/executors.json" <<'EXECUTORS'
[{"agentId":"Merchant","host":"merchant","port":19084,"tokenFile":"/secrets/reader"},
 {"agentId":"Calendar","host":"calendar","port":19097,"tokenFile":"/secrets/calendar-reader"}]
EXECUTORS
mkdir "$dir/roles" "$dir/pins" "$dir/journal" "$dir/calendar" "$dir/spent"
for name in SearchAgent-A SearchAgent-B SearchAgent-C ComparisonAgent PlannerAgent OrderAgent PaymentAgent SchedulerAgent BookingAgent CalendarAgent Merchant Calendar Orchestrator; do
  mkdir "$dir/pins/$name" "$dir/agents/$name" "$dir/agents/$name/keys" "$dir/agents/$name/contracts"
  openssl genpkey -algorithm ED25519 -outform DER -out "$dir/roles/$name.pk8"
  openssl pkey -inform DER -in "$dir/roles/$name.pk8" -pubout -outform DER -out "$dir/$name.der"
  digest=$(openssl dgst -sha256 -r "$dir/$name.der" | cut -d ' ' -f 1)
  cp "$dir/$name.der" "$dir/agents/$name/keys/$digest.pub"
  mv "$dir/$name.der" "$dir/pins/$name/$digest.pub"
done
openssl rand -hex 32 > "$dir/reader"
openssl rand -hex 32 > "$dir/calendar-reader"
printf 'DEMO_PRIVATE=./%s\n' "$dir" >> "$dir/runtime.env"
prepare_apps
echo "Prepared $dir"
