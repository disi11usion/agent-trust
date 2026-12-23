#!/usr/bin/env bash
# No sudo, no token replacement and no automatic timer activation.
set -euo pipefail
umask 077
[[ "$PWD" == "$HOME/agent-trust" && "$(id -un)" == ubuntu ]]
python3 -c 'import sys; sys.exit(sys.version_info < (3, 11))'
test "$(podman --version)" = "podman version 6.2.1"
test "$(loginctl show-user ubuntu -p Linger --value)" = yes
test -s private/pull/token
systemctl is-active --quiet caddy.service
cmp control/host/Caddyfile.origin /etc/caddy/Caddyfile
test -w /srv/agent-trust/run-orchestrator && test -w /srv/agent-trust/run && test -w /srv/agent-trust/sites
openssl x509 -in private/pull/recipient.crt -noout -checkend 86400
install -m 644 control/host/init-db.sh .
install -m 700 control/host/prepare.sh .
if [[ ! -e private/demo ]]; then sh prepare.sh demo; fi
mkdir -p "$HOME/.config/systemd/user"
install -m 644 control/pull/agent-trust*.* "$HOME/.config/systemd/user/"
systemctl --user daemon-reload
python3 -B control/manage.py bootstrap
systemctl --user enable --now agent-trust.service
python3 -B control/manage.py status
