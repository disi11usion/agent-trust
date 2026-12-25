"""Run both public route tables against a dummy SPA in a networkless, disposable Caddy."""
from pathlib import Path
import re
import subprocess

root = Path(__file__).resolve().parents[2]
image = re.search(r"image: (docker.io/library/caddy@sha256:[0-9a-f]{64})",
                  (root / "deploy/podman/edge.yaml").read_text())[1]
probe = """
set -eu
cat > /tmp/Caddyfile
mkdir /tmp/site
echo workbench > /tmp/site/index.html
caddy run --config /tmp/Caddyfile >/tmp/log 2>&1 &
trap 'kill $! 2>/dev/null || true' EXIT
url=http://127.0.0.1:18080
for i in 1 2 3 4 5; do
    if wget -qO- --header='CF-Connecting-IP: 127.0.0.1' "$url/" | grep -q workbench; then break; fi
    sleep 1
done
wget -qO- --header='CF-Connecting-IP: 127.0.0.1' "$url/" | grep -q workbench || { cat /tmp/log; exit 1; }
for path in /v1/evidence /v1/evidence/calls /v1/evidence/results /v1/evidence/acks /v1/evidence/runs/end /v1/evidence/conclusions /v1/evidence/executions /run/v1/evidence/calls /v1/runs /run/v1/runs /v1/query/tasks /v1/client/requests; do
    response=$(wget -S -O- --header='CF-Connecting-IP: 127.0.0.1' --post-data='{}' "$url$path" 2>&1 || true)
    echo "$response" | grep -q 'HTTP/1.1 404' || { echo "$response"; exit 1; }
    echo "$path 404"
done
"""
for name in ("Caddyfile", "Caddyfile.origin"):
    config_file = (root / "deploy/host" / name).read_text()
    for index, text in enumerate(config_file.split("# Trace site")):
        # Preserve the site's request matchers, handles and fallback. Never request a certificate.
        start = text.index("\t@untrusted" if name.endswith(".origin") else "\tencode zstd gzip")
        site = re.sub(r"root \* /srv[^\n]*", "root * /tmp/site", text[start:])
        # Substitute only the final SPA upstream. Keep the actual route matchers.
        site = site[:site.rindex("\thandle {")] + "\thandle {\n root * /tmp/site\n file_server\n }\n}\n"
        config = "{\n admin off\n}\nhttp://127.0.0.1:18080 {\n" + site
        print(name, flush=True)
        subprocess.run(["podman", "run", "--rm", "-i", "--pull=never", "--network=none",
                        "--cap-drop=all", "--user=65534", "--read-only", "--tmpfs=/tmp",
                        "-e", "XDG_CONFIG_HOME=/tmp/config", "--entrypoint=sh", image,
                        "-c", probe.replace("for path in ", "for path in " + ("/api/tasks " if index else "/trace-api/tasks "))], input=config, text=True, check=True)
