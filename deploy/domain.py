"""Stage a hostname on an existing IP deployment and preserve the working IP until TLS is verified."""
import argparse
import ipaddress
import os
from pathlib import Path
import re
import subprocess

BASE = Path(__file__).resolve().parent
PRIVATE = BASE / "private/demo"
RUNTIME = PRIVATE / "runtime.env"
BACKUP = PRIVATE / "runtime.before-domain"
STAGE = PRIVATE / "Caddyfile.stage"
FINAL = PRIVATE / "Caddyfile.domain"


def render(base, initial, ip, host):
    if not ipaddress.IPv4Address(ip).is_global or ipaddress.IPv4Address(ip).is_multicast:
        raise ValueError("Expected the existing public IPv4 address")
    label = r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"
    if len(host) > 253 or not re.fullmatch(rf"(?:{label}\.)+[a-z]{{2,63}}", host):
        raise ValueError("Expected a DNS hostname")
    if f"default_sni {ip}" not in initial or "profile shortlived" not in initial:
        raise ValueError("Start with the matching public-ip.py configuration")
    # Serve only a readiness marker on the new host until a trusted certificate is available.
    stage = initial + f"""
https://{host} {{
    respond /domain-ready "ready" 200
    respond "Preparing HTTPS" 503
}}
"""
    # Keep the IP certificate: the TLS handshake precedes the redirect for old bookmarks.
    final = base.replace("admin off", f"admin off\n\tdefault_sni {ip}") + f"""
http://{ip} {{
    redir https://{host}{{uri}} 302
}}

https://{ip} {{
    tls {{
        issuer acme {{
            dir https://acme-v02.api.letsencrypt.org/directory
            profile shortlived
        }}
    }}
    @write not method GET HEAD
    respond @write 403
    redir https://{host}{{uri}} 302
}}
"""
    return stage, final


def compose(*args, extra=None):
    command = ["sudo", "docker", "compose", "-p", "agent-trust-demo", "-f", "compose.yaml",
               "--env-file", str(RUNTIME)]
    if extra:
        command += ["--env-file", str(extra)]
    subprocess.run(command + list(args), cwd=BASE, stdin=subprocess.DEVNULL, check=True)


def get(host, path):
    # A local check with real hostname validation avoids stale resolver caches on the VM.
    return subprocess.check_output(["curl", "--noproxy", "*", "--resolve", f"{host}:443:127.0.0.1",
                                    "-fsS", "--max-time", "8", f"https://{host}{path}"])


def write_env(original, settings):
    lines = [line for line in original.splitlines() if line.partition("=")[0] not in settings]
    target = PRIVATE / "runtime.domain.new"
    target.write_text("\n".join(lines + [f"{k}={v}" for k, v in settings.items()]) + "\n")
    target.replace(RUNTIME)


def recreate(*services, extra=None):
    compose("up", "-d", "--no-deps", "--force-recreate", "--wait", "--wait-timeout", "120",
            *services, extra=extra)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["validate", "stage", "activate", "rollback"])
    parser.add_argument("ip")
    parser.add_argument("host")
    args = parser.parse_args()
    host, ip = args.host, args.ip
    os.umask(0o077)
    initial = (PRIVATE / "Caddyfile.ip").read_text()
    stage, final = render((BASE / "Caddyfile").read_text(), initial, ip, host)
    original = RUNTIME.read_text()
    if "DEMO_DATABASE=agent_trust_demo" not in original.splitlines():
        raise ValueError("Expected an isolated demo")
    if args.action == "rollback":
        if f"DEMO_HOST={ip}" not in BACKUP.read_text().splitlines():
            raise ValueError("Unexpected rollback target")
        write_env(BACKUP.read_text(), {})
        recreate("api", "edge")
        return
    if f"DEMO_HOST={ip}" not in original.splitlines():
        raise ValueError("Expected current IP configuration")
    settings = dict(DEMO_HOST=host, DEMO_ORIGIN="https://" + host, DEMO_CADDYFILE="private/demo/Caddyfile.domain")
    overrides = PRIVATE / "domain-stage.env"
    if args.action in ("validate", "stage"):
        STAGE.write_text(stage)
        FINAL.write_text(final)
        overrides.write_text("DEMO_CADDYFILE=private/demo/Caddyfile.stage\n")
        target = PRIVATE / "domain-final.env"
        target.write_text("".join(f"{k}={v}\n" for k, v in settings.items()))
        for env in (overrides, target):
            compose("run", "--rm", "--no-deps", "-T", "edge", "caddy", "validate",
                    "--config", "/etc/caddy/Caddyfile", extra=env)
        if args.action == "validate":
            return
        if BACKUP.exists() and BACKUP.read_text() != original:
            raise ValueError("Preserve the existing rollback configuration")
        BACKUP.write_text(original)
        try:
            recreate("edge", extra=overrides)
            if b"AgentTrust" not in get(ip, "/"):
                raise RuntimeError("IP verification failed")
        except Exception:
            recreate("edge")
            raise
        return
    if BACKUP.read_text() != original or FINAL.read_text() != final or get(host, "/domain-ready") != b"ready":
        raise RuntimeError("Staging or TLS verification incomplete")
    try:
        write_env(original, settings)
        recreate("api", "edge")
        if b"AgentTrust" not in get(host, "/") or get(host, "/api/tasks").strip() != b"[]":
            raise RuntimeError("Failed to verify the new origin")
    except Exception:
        write_env(original, {})
        recreate("api", "edge")
        raise


if __name__ == "__main__":
    main()
