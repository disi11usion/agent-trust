"""Exercise independent JVMs against only the project test database."""
import http.cookiejar
import json
from pathlib import Path
import socket
import subprocess
import time
import urllib.error
import urllib.request
from contextlib import contextmanager


backend = Path(__file__).resolve().parents[1] / "backend"
jar = next((backend / "target").glob("agent-trust-*.jar"))
client = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))


def request(path, body=None, browser=client):
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(base + path, data=data, headers={"Content-Type": "application/json"})
    with browser.open(req, timeout=8) as response:
        return json.load(response)


@contextmanager
def service(directory, telemetry=False, rate=1, artifact=jar, verify_only=False, schema_query="", anchors=None, guard=None,
            search_keys=None, search_port=None, merchant_port=None, merchant_reader=None):
    global base
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    base = f"http://127.0.0.1:{port}"
    with open("target/restart-test.log", "a") as log:
        process = subprocess.Popen([
            "java", "-jar", str(artifact), f"--agenttrust.telemetry.enabled={str(telemetry).lower()}",
            f"--agenttrust.telemetry.sample-rate={rate}", f"--server.port={port}", f"--agenttrust.keys={directory}",
            f"--agenttrust.verify-only={str(verify_only).lower()}",
            f"--spring.flyway.enabled={str(not verify_only).lower()}",
            f"--spring.datasource.hikari.read-only={str(verify_only).lower()}",
            *([f"--agenttrust.search.keys={search_keys}"] if search_keys else []),
            *(["--agenttrust.search.mode=remote", f"--agenttrust.search.base-port={search_port}"] if search_port else []),
            *([f"--agenttrust.merchant.port={merchant_port}", f"--agenttrust.merchant.reader={merchant_reader}"]
              if merchant_port and merchant_reader else []),
            *([f"--agenttrust.anchors={anchors}"] if anchors else []),
            *([f"--agenttrust.anchor-guard={guard}"] if guard else []),
            "--spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test" + schema_query
        ], stdout=log, stderr=subprocess.STDOUT)
        try:
            for _ in range(150):
                if process.poll() is not None:
                    raise RuntimeError("Startup failed. See target/restart-test.log")
                try:
                    if request("/actuator/health")["status"] == "UP":
                        break
                except urllib.error.URLError:
                    time.sleep(.2)
            else:
                raise TimeoutError("Service unavailable")
            yield process.pid
        finally:
            if process.poll() is None:
                process.terminate()
                process.wait(timeout=15)
