#!/usr/bin/env bash
# One-time setup from the operator's machine. Never send the backup decryption key.
set -euo pipefail
umask 077
ip=${1:?Usage: bash deploy/pull/bootstrap.sh PUBLIC_IPV4 /path/to/recipient.crt}
cert=${2:?Missing backup recipient certificate}
[[ "$ip" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]] || exit 2
stage=$(mktemp -d)
trap 'rm -rf -- "$stage"' EXIT
openssl x509 -in "$cert" -out "$stage/recipient.crt"
openssl x509 -in "$stage/recipient.crt" -noout -checkend 86400
cd "$(dirname "$0")/.."
cp pull/{github_release.py,payload.py,update.py,install.sh,agent-trust-pull.service,agent-trust-pull.timer} "$stage/"
access=(-o IdentitiesOnly=yes -o StrictHostKeyChecking=yes -o UserKnownHostsFile=private/access/known_hosts
        -i private/access/lightsail)
remote="ubuntu@$ip"
ssh "${access[@]}" "$remote" 'set -eu; cd ~/agent-trust; test -s private/demo/runtime.env; mkdir -p -m 700 private/pull-install'
scp "${access[@]}" "$stage"/* "$remote:agent-trust/private/pull-install/"
ssh -t "${access[@]}" "$remote" 'cd ~/agent-trust && bash private/pull-install/install.sh'
