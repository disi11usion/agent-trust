"""Temporary, loopback-only DIST-43 processes. No project credentials go to the agents."""
from base64 import b64encode, b64decode
from contextlib import ExitStack, contextmanager
from hashlib import sha256
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Event, Thread
import json
import socket
import subprocess
import tempfile
import time
import urllib.error
import urllib.request
import uuid

from restart_fixture import generate_keys
from restart_server import backend

binary = backend.parent / "mock-agents/target/release/agent"


def ports():
    for _ in range(100):
        with ExitStack() as stack:
            try:
                for offset in range(18):
                    sock = stack.enter_context(socket.socket())
                    sock.bind(("127.0.0.1", start + offset if offset else 0))
                    if not offset:
                        start = sock.getsockname()[1]
                return start
            except (OSError, OverflowError):
                continue
    raise RuntimeError("No consecutive loopback ports")


def exchange(port, path, data=None):
    req = urllib.request.Request(f"http://127.0.0.1:{port}{path}", data=data,
                                 headers={"Content-Type": "application/json"})
    try:
        response = urllib.request.urlopen(req, timeout=3)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        return response.status, response.read()


def wire(port, path, data=None, expected=200):
    status, body = exchange(port, path, data)
    assert status == expected, (path, status, expected)
    return body


def sign(folder, value, kind="ticket"):
    raw = json.dumps(value, ensure_ascii=False).encode()
    with tempfile.NamedTemporaryFile() as data:
        data.write(f"AgentTrust/{kind}/v1\n".encode() + raw)
        data.flush()
        signature = subprocess.check_output(["openssl", "pkeyutl", "-sign", "-rawin", "-inkey",
                                             folder / "platform.pk8", "-in", data.name])
    return json.dumps(dict(payload=b64encode(raw).decode(), signature=b64encode(signature).decode(),
                           keyId=sha256((folder / "platform.pub").read_bytes()).hexdigest())).encode()


def sample_ticket():
    new = lambda: str(uuid.uuid4())
    now = int(time.time() * 1000)
    plan = new()
    digest = sha256(f"AgentTrust/search-params/v1\nSEARCH\ncatalog_search\n{plan}\nA\nKB-1".encode()).hexdigest()
    return dict(version=2, taskId=new(), rootEventId=new(), startEventId=new(), startHash="a"*64,
                  attemptId=new(), delegationId=new(), authorizationId=new(), authorizationVersion=1,
                  agentId="SearchAgent-A", action="SEARCH", tool="catalog_search",
                  parameters=dict(planId=plan, merchantId="A", productId="KB-1"), requestDigest=digest,
                  issuedAt=now, expiresAt=now+2000, fixture=dict(scenario="STANDARD", probe=False, retry=False))


def protocol_checks(root, port):
    ticket = sample_ticket()
    path = "/v1/dispatch"
    lookup = "/v1/attempts/" + ticket["attemptId"]
    wire(port, lookup, expected=404)
    signed = sign(root, ticket)
    first = wire(port, path, signed)
    assert first == wire(port, path, signed) == wire(port, lookup)
    wire(port, path, sign(root, dict(ticket, taskId=str(uuid.uuid4()))), 409)
    wire(port+2, path, signed, 403)
    wire(port, path, sign(root, ticket, "agent-result"), 401)
    wire(port, path, sign(root / "B", ticket), 401)
    wire(port, path, sign(root, dict(ticket, requestDigest="0"*64)), 403)
    wire(port, path, sign(root, dict(ticket, issuedAt=1, expiresAt=2)), 403)
    wire(port, path, b"x"*16385, 413)
    print("Ticket signature, recipient, digest, expiry, idempotency, conflict, size and lookup verified")


class Relay(BaseHTTPRequestHandler):
    """Test-only fault injection on B. The other two roles use direct connections."""
    def log_message(self, *args):
        pass

    def relay(self, body=None):
        fixture = self.server
        try:
            status, raw = exchange(fixture.upstream, self.path, body)
        except urllib.error.URLError:
            self.send_error(503)
            return
        if body is None:
            fixture.lookups += 1
        if status != 200 or body is None:
            return self.forward(status, raw)
        if fixture.mode in (429, 408):
            return self.forward(fixture.mode, b"")
        if fixture.mode == "pause":
            fixture.ready.set()
            fixture.release.wait(5)
            return
        elif fixture.mode == "drop":
            return
        elif fixture.mode == "replay":
            raw = fixture.previous
        elif fixture.mode:
            result = json.loads(b64decode(json.loads(raw)["payload"]))
            if fixture.mode == "expire":
                result["completedAt"] = 1
            if fixture.mode == "price":
                result["content"]["priceMinor"] = 1
            if fixture.mode == "forge":
                result["merchantReceipt"] = json.loads(sign(fixture.root / "B", {}, "merchant-receipt"))
            if fixture.mode == "omit":
                result["merchantReceipt"] = None
            if fixture.mode == "swap":
                result["merchantReceipt"] = json.loads(b64decode(json.loads(fixture.previous)["payload"]))["merchantReceipt"]
            if fixture.mode == "digest":
                result["ticketDigest"] = "1"*64
            raw = sign(fixture.root / ("A" if fixture.mode == "impostor" else "B"), result,
                       "ticket" if fixture.mode == "domain" else "agent-result")
            if fixture.mode == "tamper":
                changed = json.loads(raw)
                changed["payload"] = b64encode(b'{}').decode()
                raw = json.dumps(changed).encode()
        else:
            fixture.previous = raw
        self.forward(status, raw)

    def forward(self, status, raw):
        self.send_response(status)
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self):
        self.relay()

    def do_POST(self):
        self.relay(self.rfile.read(int(self.headers["Content-Length"])))


def stop(process):
    if process.poll() is None:
        process.terminate()
        process.wait(5)


@contextmanager
def agents(root, base, *, direct=False):
    generate_keys(str(root))
    processes = {}
    with ExitStack() as stack:
        for role, offset in zip("ABC", [0, 1 if direct else 3, 2]):
            folder = root / role
            folder.mkdir()
            generate_keys(str(folder))
            public = (folder / "platform.pub").read_bytes()
            name = "SearchAgent-" + role
            pins = root / "pins" / name
            pins.mkdir(parents=True)
            (pins / (sha256(public).hexdigest() + ".pub")).write_bytes(public)
            process = subprocess.Popen([binary], env=dict(AGENT_ID=name, AGENT_PORT=str(base+offset),
                MERCHANT_PORT=str(base+4), PLATFORM_PUBLIC=str(root / "platform.pub"), AGENT_PRIVATE=str(folder / "platform.pk8")))
            processes[role] = process
            stack.callback(stop, process)
            for _ in range(100):
                assert process.poll() is None
                try:
                    assert wire(base+offset, "/healthz") == b"ok"
                    break
                except urllib.error.URLError:
                    time.sleep(.03)
            else:
                raise TimeoutError(name)
        from role_fixture import workers
        workers(stack, root, base, processes)
        if direct:
            yield processes, None
            return
        relay = stack.enter_context(ThreadingHTTPServer(("127.0.0.1", base+1), Relay))
        relay.upstream, relay.root, relay.mode = base+3, root, ""
        relay.lookups, relay.ready, relay.release = 0, Event(), Event()
        Thread(target=relay.serve_forever, daemon=True).start()
        stack.callback(relay.shutdown)
        stack.callback(relay.release.set)
        yield processes, relay
