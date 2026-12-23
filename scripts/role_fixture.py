"""Independent signing identities and a comparison relay for the role acceptance tests."""
from base64 import b64decode
from hashlib import sha256
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Thread
import json
import subprocess
import time
import urllib.error
import uuid

from restart_fixture import generate_keys
from search_fixture import binary, sign, stop, wire

ROLES = ["ComparisonAgent", "PlannerAgent", "OrderAgent", "PaymentAgent", "SchedulerAgent", "BookingAgent", "CalendarAgent"]


def workers(stack, root, base, processes):
    for name in ROLES:
        folder = root / name
        folder.mkdir()
        generate_keys(str(folder))
        key = (folder / "platform.pub").read_bytes()
        pins = root / "pins" / name
        pins.mkdir(parents=True)
        (pins / (sha256(key).hexdigest() + ".pub")).write_bytes(key)
        launch(stack, root, base, processes, name)


def launch(stack, root, base, processes, name):
    folder = root / name
    search = name in ("A", "B", "C")
    port = base + ({"A": 0, "B": 3, "C": 2}[name] if search else 5 + ROLES.index(name))
    identity = "SearchAgent-" + name if search else name
    process = subprocess.Popen([binary], env=dict(AGENT_ID=identity, AGENT_PORT=str(port), MERCHANT_PORT=str(base+4),
        PLATFORM_PUBLIC=str(root / "platform.pub"), AGENT_PRIVATE=str(folder / "platform.pk8")))
    processes[name] = process
    stack.callback(stop, process)
    for _ in range(100):
        assert process.poll() is None
        try:
            assert wire(port, "/healthz") == b"ok"
            break
        except urllib.error.URLError:
            time.sleep(.025)
    else:
        raise TimeoutError(name)


class Fault(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        self.send_error(404)

    def do_POST(self):
        raw_ticket = self.rfile.read(int(self.headers["Content-Length"]))
        ticket = json.loads(b64decode(json.loads(raw_ticket)["payload"]))
        assert all(set(row) == {"id", "merchantId", "amountMinor"} for row in ticket["parameters"])
        self.server.received += 1
        if self.server.mode in (429, 408):
            self.send_error(self.server.mode)
            return
        if self.server.mode == "timeout":
            time.sleep(1.8)
            return
        result = {"version": 3, "ticketDigest": sha256(b64decode(json.loads(raw_ticket)["payload"])).hexdigest(),
                  "attemptId": ticket["attemptId"], "agentId": "ComparisonAgent",
                  "completedAt": int(time.time()*1000),
                  "content": {"selectedId": str(uuid.uuid4())} if self.server.mode == "unknown" else {"wrong": "x"}}
        body = sign(self.server.folder, result, "agent-result")
        self.send_response(200)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


def comparison_faults(root, port, run, check):
    with ThreadingHTTPServer(("127.0.0.1", port), Fault) as server:
        server.folder = root / "ComparisonAgent"
        server.received = 0
        Thread(target=server.serve_forever, daemon=True).start()
        try:
            cases = [(429, "RESULT_UNKNOWN"), (408, "RESULT_UNKNOWN"), ("unknown", "UNKNOWN_QUOTE"),
                     ("malformed", "INVALID_AGENT_RESULT"), ("timeout", "RESULT_UNKNOWN")]
            for mode, reason in cases:
                server.mode = mode
                path, result = run()
                check(path, result, "ComparisonAgent", reason)
            assert server.received == len(cases)
        finally:
            server.shutdown()
