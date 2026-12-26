"""Test trust pins, replay and startup order with real processes on a disposable schema."""
from base64 import b64encode
from contextlib import ExitStack, contextmanager
import json
import os
from pathlib import Path
import subprocess
import tempfile
import time

from scripts.local.local_stack import Stack, generate, prepare_keys, processes
from scripts.integration.wire60 import backend, digest, exchange, isolated_schema, ports, read_sql, ready, sign, stop


@contextmanager
def running(before=False, setup=None, configure=None):
    os.chdir(backend)
    with tempfile.TemporaryDirectory() as folder, isolated_schema() as schema, ExitStack() as resources:
        s = Stack(backend.parent, True)
        s.state = Path(folder)
        s.identities = s.state / "identities"
        s.platform = s.identities / "Platform"
        s.base = ports()
        s.api = s.base + 10
        s.evidence = s.base + 9
        s.runner = s.base + 8
        s.sql = lambda query: read_sql(schema, query)
        prepare_keys(s)
        s.schema = schema
        if setup:
            setup(s)
        log = resources.enter_context(open("target/manifest.log", "w"))
        apps = list(processes(s, False))
        if configure:
            configure(s, apps)
        s.peers = {}
        s.apps = {app.name: app for app in apps}

        def start(app):
            if app.name == "Platform":
                app.command = [arg.replace("local_stack", schema) for arg in app.command]
                if "AGENT_TRUST_DB_PASSWORD" in os.environ:
                    app.env["AGENT_TRUST_DB_PASSWORD"] = os.environ["AGENT_TRUST_DB_PASSWORD"]
            proc = subprocess.Popen(app.command, env=app.env, cwd=app.cwd, stdout=log, stderr=log)
            resources.callback(stop, proc)
            ready(proc, app.port, app.health)
            s.peers[app.name] = proc

        def restart(name):
            stop(s.peers[name])
            start(next(a for a in apps if a.name == name))

        s.restart = restart
        for app in (apps[1:] + apps[:1] if before else apps):
            start(app)
        for _ in range(160):
            if len(json.loads(exchange(s.api, "/api/agents"))) == 13:
                break
            time.sleep(.1)
        else:
            raise AssertionError(s.sql("select reason,count(*) from evidence_rejections group by reason"))
        yield s


def rotate(s, role, value):
    # A replaced key must not lock its owner out, or hide the other agents.
    keys = s.identities / "agents" / role / "keys"
    old, = keys.iterdir()
    old.unlink()
    fresh = s.state / "rotated"
    generate(fresh)
    raw = (fresh / "platform.pub").read_bytes()
    (keys / (digest(raw) + ".pub")).write_bytes(raw)
    s.restart("Platform")
    assert role not in {a["agentId"] for a in json.loads(exchange(s.api, "/api/agents"))}
    now = int(time.time() * 1000)
    renewed = sign(fresh, value | dict(issuedAt=now, expiresAt=now + 500000), "agent-manifest")
    exchange(s.evidence, "/v1/evidence/manifests", renewed)
    assert len(json.loads(exchange(s.api, "/api/agents"))) == 13


def verify(s):
    path = "/v1/evidence/manifests"
    role = "PlannerAgent"
    contract = (s.root / "mock-agents/contracts/PlannerAgent.json").read_bytes()
    now = int(time.time() * 1000)
    value = dict(manifestVersion=1, agentId=role, protocolVersions=[60], issuedAt=now,
                 expiresAt=now + 500000, contract=b64encode(contract).decode())

    def send(status, **changes):
        raw = sign(s.identities / role, value | changes, "agent-manifest")
        return exchange(s.evidence, path, raw, expected=status)

    assert send(200) == send(200)
    send(403, agentId="Other")
    send(403, issuedAt=now - 2000, expiresAt=now - 1)
    send(409, issuedAt=now - 1000)
    send(403, contract=b64encode(contract + b" ").decode())
    send(400, unknown=True)
    send(400, contract=b64encode(contract.ljust(16385)).decode())
    raw = json.loads(sign(s.identities / role, value, "agent-manifest"))
    raw["payload"] = "e30="
    exchange(s.evidence, path, raw, expected=400)
    exchange(s.evidence, path, b"*" * 32769, expected=413)
    assert s.sql("select count(*) from evidence_rejections where kind='agent-manifest'") == "8"
    assert s.sql("select count(*) from agent_contracts") == "13"
    first = json.loads(exchange(s.api, "/api/agents"))
    assert all(60 in agent["protocolVersions"] and agent["contractVersion"] == 1 for agent in first)
    s.restart("Platform")
    assert first == json.loads(exchange(s.api, "/api/agents"))
    exchange(s.evidence, "/api/agents", expected=404)
    assert all("token" not in a and "address" not in a for a in first)
    rotate(s, role, value)
    print("13 agents, 8 rejections, idempotent renewal and restart verified", flush=True)


if __name__ == "__main__":
    # Scenario suites already exercise platform-first startup.
    with running(before=True) as stack:
        verify(stack)
