#!/usr/bin/env bash
# First installation only. The host must already have a repository-scoped read token.
set -euo pipefail
umask 077
ip=${1:?Expected Lightsail IPv4 and backup recipient certificate}
cert=${2:?Expected public recipient certificate}
[[ "$ip" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]] || exit 2
stage=$(mktemp -d)
trap 'rm -rf -- "$stage"' EXIT
openssl x509 -in "$cert" -out "$stage/recipient.crt"
openssl x509 -in "$stage/recipient.crt" -noout -checkend 86400
cd "$(dirname "$0")/.."
access=(-o BatchMode=yes -o IdentitiesOnly=yes -o StrictHostKeyChecking=yes
        -o UserKnownHostsFile=private/access/known_hosts -i private/access/lightsail)
remote="ubuntu@$ip"
COPYFILE_DISABLE=1 tar -cf "$stage/control.tar" manage.py stack.py snapshot.py rehearsal/runtime.py \
  podman/*.yaml host/Caddyfile* host/*.sh host/agent-trust.conf pull/*.py pull/install.sh pull/agent-trust*.service pull/agent-trust*.timer
ssh "${access[@]}" "$remote" 'set -eu; cd ~/agent-trust; test -s private/pull/token; test ! -e control; test ! -e release; test ! -e private/demo; mkdir -m 700 control'
scp "${access[@]}" "$stage/control.tar" "$remote:agent-trust/control/"
scp "${access[@]}" "$stage/recipient.crt" "$remote:agent-trust/private/pull/"
ssh "${access[@]}" "$remote" 'set -eu; cd ~/agent-trust; tar -xf control/control.tar -C control; unlink control/control.tar; bash control/pull/install.sh'
