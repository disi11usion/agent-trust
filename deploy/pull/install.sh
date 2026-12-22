#!/usr/bin/env bash
# Run on the existing domain host. Read the scoped token only from a terminal.
set -euo pipefail
umask 077
[[ "$PWD" == /home/ubuntu/agent-trust && "$(id -un)" == ubuntu && -t 0 ]]
test -s private/demo/runtime.env && test -s release/app.jar || exit 1
python3 -c 'import sys; sys.exit(sys.version_info < (3, 10))'
sudo -n docker compose version
mkdir -p -m 700 private/pull
read -rsp 'Read-only GitHub token for agent-trust: ' token
echo
[[ -n "$token" ]]
printf '%s\n' "$token" > private/pull-install/token
unset token
chmod 600 private/pull-install/token
if systemctl is-active --quiet agent-trust-pull.timer; then
  sudo -n systemctl stop agent-trust-pull.timer
fi
exec 9>private/pull/lock
flock -n 9 || { echo 'Wait for the running deployment to finish.' >&2; exit 1; }
for file in github_release.py payload.py update.py recipient.crt token; do
  mv "private/pull-install/$file" private/pull/
done
sudo -n install -m 644 private/pull-install/agent-trust-pull.{service,timer} /etc/systemd/system/
sudo -n systemctl daemon-reload
flock -u 9
python3 -B private/pull/update.py --check
sudo -n systemctl enable --now agent-trust-pull.timer
sudo -n systemctl list-timers agent-trust-pull.timer
