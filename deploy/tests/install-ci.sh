#!/usr/bin/env bash
# Only for disposable GitHub-hosted Ubuntu runners.
set -euo pipefail
[[ "$GITHUB_ACTIONS" == true && "$RUNNER_ENVIRONMENT" == github-hosted && "$(uname -m)" == x86_64 ]]
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
cd "$tmp"
curl --fail --location --retry 3 --proto '=https' https://github.com/mgoltzsche/podman-static/releases/download/v6.2.1/podman-linux-amd64.tar.gz -o runtime.tgz
echo 'e95435d3ad37be41ec00a6b10ea5063563c9f8b485da47fbb1cbc21eb102464f  runtime.tgz' | sha256sum -c -
tar xzf runtime.tgz
sudo apt-get update -qq
sudo apt-get install -y --no-install-recommends uidmap fuse-overlayfs golang-github-containers-common dbus-user-session
set -eu
base=podman-linux-amd64/usr/local
test "$("$base/bin/podman" --version)" = "podman version 6.2.1"
for f in /usr/local/bin/{podman,pasta,passt} /usr/local/lib/podman /usr/local/libexec/podman/quadlet /etc/containers/containers.conf.d/62-agent-trust.conf; do test ! -e "$f"; done
if dpkg-query -W -f='${db:Status-Status}' podman 2>/dev/null | grep -qx installed; then
  test "$(apt-get -s purge podman | awk '/^(Purg|Remv) / {print $2}')" = podman
  sudo env NEEDRESTART_MODE=l DEBIAN_FRONTEND=noninteractive apt-get -y purge podman
fi
for bin in podman passt pasta passt.avx2 pasta.avx2; do
  sudo install -m755 "$base/bin/$bin" /usr/local/bin/
done
sudo install -d /usr/local/lib/podman /usr/local/libexec/podman /etc/containers/containers.conf.d
sudo install -m755 "$base/bin/runc" "$base"/lib/podman/* /usr/local/lib/podman/
sudo install -m755 "$base/libexec/podman/quadlet" /usr/local/libexec/podman/
for kind in user system; do
  sudo install -d "/usr/local/lib/systemd/$kind-generators"
  sudo ln -s /usr/local/libexec/podman/quadlet "/usr/local/lib/systemd/$kind-generators/podman-$kind-generator"
done
sudo install -D -m644 "$base/lib/systemd/user/podman-user-wait-network-online.service" /usr/local/lib/systemd/user/podman-user-wait-network-online.service
sudo tee /etc/containers/containers.conf.d/62-agent-trust.conf >/dev/null <<'CONF'
[engine]
lock_type = "file"
helper_binaries_dir = ["/usr/local/lib/podman"]
conmon_path = ["/usr/local/lib/podman/conmon"]
cgroup_manager = "systemd"
runtime = "runc"
[engine.runtimes]
runc = ["/usr/local/lib/podman/runc"]
CONF
if test -f /etc/apparmor.d/podman; then
  sed 's!profile podman /usr/bin/podman !profile podman-local /usr/local/bin/podman !' /etc/apparmor.d/podman | sudo tee /etc/apparmor.d/podman-local >/dev/null
  sudo apparmor_parser -r /etc/apparmor.d/podman-local
fi
sudo systemctl daemon-reload
systemctl --user daemon-reload
hash -r
podman system renumber
type -a podman
podman --version
test "$(podman info --format '{{.Version.Version}} {{.Host.Security.Rootless}} {{.Host.NetworkBackend}} {{.Host.CgroupManager}}')" = "6.2.1 true netavark systemd"
