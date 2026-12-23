"""Loopback-only current platform harness with explicit EVID-57 compatibility. Ephemeral identities and a private schema on agent_trust_test."""
from base64 import b64decode
from contextlib import ExitStack, contextmanager
from hashlib import sha256
from http.cookiejar import CookieJar
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import time
from urllib.error import HTTPError, URLError
from urllib.request import build_opener, HTTPCookieProcessor, Request, ProxyHandler

from legacy_runtime import EXTERNAL_57, archived_binaries, baseline
from merchant_fixture import Merchant
from restart_fixture import generate_keys, migration_schema
from restart_server import backend, jar
from search_fixture import binary, stop

ROLES = {"SearchAgent-A": 0, "SearchAgent-B": 1, "SearchAgent-C": 2,
         "ComparisonAgent": 5, "PlannerAgent": 6, "OrderAgent": 7, "Orchestrator": 8}
PURCHASE = "比较三家商户，购买最低价的同款机械键盘，预算500元"
OPEN = "比较三家商户，同款机械键盘，合理就行"
QUERY = "比较三家商户，仅查询同款机械键盘价格"


def ports():
    # Avoid collisions with outgoing ephemeral HTTP sockets during parallel acceptance.
    for _ in range(100):
        base = 21000 + 20 * secrets.randbelow(450)
        with ExitStack() as sockets:
            try:
                for port in range(base, base + 18):
                    sockets.enter_context(socket.socket()).bind(("127.0.0.1", port))
                return base
            except OSError:
                continue
    raise RuntimeError("No available test port block")


def client():
    return build_opener(ProxyHandler({}), HTTPCookieProcessor(CookieJar()))


def exchange(port, path, body=None, browser=None, expected=200):
    if body is not None and not isinstance(body, bytes):
        body = json.dumps(body, ensure_ascii=False).encode()
    req = Request(f"http://127.0.0.1:{port}{path}", data=body, headers={"Content-Type": "application/json"})
    try:
        response = (browser or client()).open(req, timeout=15)
    except HTTPError as error:
        response = error
    with response:
        raw = response.read()
        assert response.status == expected, (path, response.status, raw[:180])
        return raw


def ready(proc, port, path="/healthz"):
    for _ in range(250):
        if proc.poll() is not None:
            raise RuntimeError(f"Process {proc.pid} failed. Check target/external.log")
        try:
            raw = exchange(port, path)
            if path=="/actuator/health":
                assert json.loads(raw)["status"]=="UP"
            return
        except (URLError,AssertionError):
            time.sleep(.08)
    raise TimeoutError(path)


class User:
    def __init__(self, port, text=PURCHASE, domain="procurement-v1"):
        self.port, self.browser, self.path = port, client(), "/api/tasks"
        self.id = self.api("", {"originalRequest": text, "domain": domain})["task"]["id"]
        self.path += "/" + self.id

    def api(self, suffix, body=None, expected=200):
        return json.loads(exchange(self.port, self.path + suffix, body, self.browser, expected) or b"null")

    def confirm(self, scenario="STANDARD"):
        return self.api("/confirm", dict(version=1, inputs=scenario))

    def approve(self, run):
        return self.api("/approve", dict(version=2, eventId=run["requestId"], requestHash=run["requestHash"]))

    def report(self, event):
        return json.loads(exchange(self.port, f"/api/events/{event}/trace-report", browser=self.browser))

    def wait(self, state="ENDED", timeout=16):
        until = time.monotonic() + timeout
        while True:
            graph = self.api("/graph")
            run = graph["run"]
            if run["state"] == state:
                return graph
            if time.monotonic() > until or run["state"] != "RUNNING":
                raise AssertionError((state, run, len(graph["events"])))
            time.sleep(.12 if timeout < 30 else .6)


class Stack:
    def __init__(self, stack, root, query, legacy57, faults):
        self.artifact = baseline(EXTERNAL_57) if legacy57 else jar
        self.release = archived_binaries(EXTERNAL_57) if legacy57 else binary.parent
        self.ledger = root/"executions.jsonl"
        self.stack, self.root, self.query, self.base = stack, root, query, ports()
        self.api, self.evidence, self.runner = self.base+10, self.base+9, self.base+8
        self.peers = {}
        self.log = stack.enter_context(open("target/external.log", "a"))
        generate_keys(str(root))
        self.roles = dict(ROLES)
        if not legacy57:
            self.roles["PaymentAgent"] = 12
        for name in self.roles:
            folder = root/name
            folder.mkdir()
            generate_keys(str(folder))
            key = (folder/"platform.pub").read_bytes()
            dest = root/"pins"/name
            dest.mkdir(parents=True)
            (dest/(sha256(key).hexdigest()+".pub")).write_bytes(key)
        executable = binary.parents[1]/"faults/release/merchant" if faults else self.release / "merchant"
        self.merchant = stack.enter_context(Merchant(root, self.base+4, evidence=self.evidence,
            ledger=None if legacy57 else self.ledger, executable=executable))
        for name in self.roles:
            self.launch(name)

    def launch(self, name, override=None):
        port = self.base + self.roles[name]
        env = dict(AGENT_PORT=str(port), AGENT_ID=name, MERCHANT_PORT=str(self.base+4),
                   PLATFORM_PUBLIC=str(self.root/"platform.pub"), AGENT_PRIVATE=str(self.root/name/"platform.pk8"),
                   EVIDENCE_PORT=str(self.evidence))
        if name == "Orchestrator":
            env.update(PAYMENT_AGENT_PORT=str(self.base+12),ORCHESTRATOR_PORT=str(port), AGENT_BASE_PORT=str(self.base),
                       AGENT_PINS=str(self.root/"pins"), RUN_DIR=str(self.root/"spent"))
        env.update(override or {})
        executable = self.release / ("orchestrator" if name == "Orchestrator" else "agent")
        proc = subprocess.Popen([executable], env=env, stdout=self.log, stderr=self.log)
        self.peers[name] = proc
        self.stack.callback(stop, proc)
        ready(proc, int(env["AGENT_PORT"]))
        return proc

    @contextmanager
    def platform(self, external=True, listen=False, artifact=None):
        port = self.api if external else self.base+11
        artifact = artifact or self.artifact
        flow = [] if artifact == jar else [f"--agenttrust.flow={'external' if external else 'internal'}"]
        proc = subprocess.Popen(["java","-jar",str(artifact),f"--server.port={port}", "--management.endpoints.web.exposure.include=health,metrics",
            *flow, f"--agenttrust.evidence.port={self.evidence}",
            *(["--agenttrust.evidence.enabled=true"] if listen else []),
            f"--agenttrust.keys={self.root}",f"--agenttrust.search.keys={self.root/'pins'}",
            f"--agenttrust.search.base-port={self.base}",f"--agenttrust.merchant.port={self.base+4}",
            f"--agenttrust.merchant.reader={self.root/'reader'}",
            "--spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test"+self.query],
            stdout=self.log, stderr=self.log)
        self.platform_proc = proc
        try:
            ready(proc, port, "/actuator/health")
            yield port
        finally:
            proc.terminate()
            proc.wait(15)

    def start(self, permit):
        exchange(self.runner, "/v1/runs", b64decode(permit["mandate"]), expected=202)

    def sql(self, statement):
        return read_sql(self.query, statement)

    def no_effects(self):
        assert self.sql("SELECT (SELECT count(*) FROM orders),(SELECT count(*) FROM mock_payments)")=="0|0"


@contextmanager
def fixture(start_platform=True, *, legacy57=False, faults=False, historical=False):
    old = Path.cwd()
    os.chdir(backend)
    try:
        with migration_schema(True) as query, ExitStack() as stack:
            root = Path(stack.enter_context(tempfile.TemporaryDirectory()))
            s = Stack(stack, root, query, legacy57, faults)
            if start_platform:
                stack.enter_context(s.platform())
            yield s
            if not historical:
                s.no_effects()
    finally:
        os.chdir(old)


def read_sql(query, statement):
    schema = query.removeprefix("?currentSchema=")
    assert schema.startswith("legacy_") and schema[7:].isalnum()
    return subprocess.check_output(["psql","-XAtq","-v","ON_ERROR_STOP=1","-h",str(backend.parent/".local"),
        "-p",os.getenv("AGENT_TRUST_DB_PORT","55432"),"-U","agent_trust","-d","agent_trust_test",
        "-v","schema="+schema], input='BEGIN READ ONLY; SET search_path TO :"schema";\n'+statement+';ROLLBACK;',text=True).strip()
