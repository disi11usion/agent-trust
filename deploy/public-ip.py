"""Prepare an existing demo for direct IPv4 HTTPS. Never read or print secret values to stdout."""
import ipaddress
import os
from pathlib import Path
import sys

if len(sys.argv) != 2:
    raise SystemExit("Usage: python3 public-ip.py PUBLIC_IPV4")
ip = ipaddress.IPv4Address(sys.argv[1])
if not ip.is_global or ip.is_multicast:
    raise SystemExit("Expected a public IPv4 address")

base = Path(__file__).resolve().parent
private = base / "private/demo"
env = private / "runtime.env"
lines = env.read_text().splitlines()
if "DEMO_DATABASE=agent_trust_demo" not in lines:
    raise SystemExit("Only the isolated demo database can be published")
os.umask(0o077)
config = (base / "Caddyfile").read_text()
# Browsers omit SNI when opening a literal IP, and the Docker listener sees a private address.
config = config.replace("admin off", f"admin off\n\tdefault_sni {ip}")
site = "https://{$DEMO_HOST} {"
if config.count(site) != 1:
    raise SystemExit("Unexpected Caddy configuration")
config = config.replace(site, site + """
	tls {
		issuer acme {
			dir https://acme-v02.api.letsencrypt.org/directory
			profile shortlived
		}
	}""")
(private / "Caddyfile.ip").write_text(config)
settings = {
    "DEMO_HOST": str(ip),
    "DEMO_ORIGIN": f"https://{ip}",
    "DEMO_BIND": "0.0.0.0",
    "DEMO_HTTP": "80",
    "DEMO_HTTPS": "443",
    "DEMO_CADDYFILE": "private/demo/Caddyfile.ip",
}
keep = [line for line in lines if line.partition("=")[0] not in settings]
new = private / "runtime.env.new"
new.write_text("\n".join(keep + [f"{key}={value}" for key, value in settings.items()]) + "\n")
new.replace(env)
print(f"Prepared HTTPS for {ip}. Recreate edge and api to apply.")
