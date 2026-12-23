"""Test-only merchant process, isolated files and authenticated reconciliation probes."""
from hashlib import sha256
from base64 import b64decode
import json
import secrets
import subprocess
import sys
import time
import urllib.error
import urllib.request
import http.cookiejar

from restart_fixture import generate_keys
from restart_server import request
from search_fixture import binary, sample_ticket, sign, stop, wire


class Merchant:
    def __init__(self, root, port, *, evidence=None, ledger=None, executable=None):
        self.evidence, self.ledger, self.executable = evidence, ledger, executable
        self.root, self.port, self.process = root, port, None
        folder = root / "merchant"
        folder.mkdir()
        generate_keys(str(folder))
        key = (folder / "platform.pub").read_bytes()
        pins = root / "pins" / "Merchant"
        pins.mkdir()
        (pins / (sha256(key).hexdigest() + ".pub")).write_bytes(key)
        (root / "reader").write_text(secrets.token_hex(32))

    def __enter__(self):
        self.restart()
        return self

    def restart(self, name="merchant.jsonl", *, fail_write=False, evidence=None, override=None):
        if self.process:
            stop(self.process)
        root = self.root
        command = [self.executable or binary.with_name("merchant")]
        if fail_write:
            # Limit just this process. Ignore SIGXFSZ so the merchant observes a short write and EFBIG.
            command = [sys.executable, "-c", """
import os, resource, signal, sys
signal.signal(signal.SIGXFSZ, signal.SIG_IGN)
resource.setrlimit(resource.RLIMIT_FSIZE, (256, 256))
os.execv(sys.argv[1], sys.argv[1:])
""", *command]
        env = dict(
            MERCHANT_PORT=str(self.port), MERCHANT_READER_FILE=str(root / "reader"),
            MERCHANT_PRIVATE=str(root / "merchant/platform.pk8"),
            MERCHANT_JOURNAL=str(root / name), PLATFORM_PUBLIC=str(root / "platform.pub"))
        if self.ledger:
            env.update(MERCHANT_LEDGER=str(self.ledger), EVIDENCE_PORT=str(evidence or self.evidence))
        env.update(override or {})
        self.process = subprocess.Popen(command, env=env)
        try:
            for _ in range(100):
                assert self.process.poll() is None
                try:
                    assert wire(self.port, "/healthz") == b"ok"
                    return
                except urllib.error.URLError:
                    time.sleep(.025)
            raise TimeoutError("merchant")
        except BaseException:
            stop(self.process)
            raise

    def __exit__(self, *_):
        stop(self.process)


def reconcile(path):
    before = request(path + "/graph")
    report = request(path + "/reconciliation")
    assert path.endswith(report["taskId"]) and request(path + "/graph") == before
    return report["entries"]


def merchant_checks(merchant, path):
    root, port = merchant.root, merchant.port
    task = path.split("/")[-1]
    rows = reconcile(path)
    assert len(rows) == 3 and all(r["status"] == "MATCH" and r["merchantCount"] == 1 for r in rows)
    wire(port, "/v1/calls/" + task, expected=401)
    other = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
    request("/api/tasks", {"originalRequest": "比较两家商户，仅查询同款机械键盘价格"}, other)
    try:
        request(path + "/reconciliation", browser=other)
    except urllib.error.HTTPError as error:
        assert error.code == 404
    else:
        raise AssertionError("Foreign reconciliation")
    quote = "/v1/quotes"
    original = (root / "merchant.jsonl").read_bytes()
    wire(port, quote, b'{}', 400)
    ticket = dict(sample_ticket(), taskId=task)
    wire(port, quote, sign(root / "A", ticket), 401)
    for changes in [dict(action="PAY"), dict(tool="other"), dict(requestDigest="0"*64),
                    dict(parameters=dict(ticket["parameters"], productId="OTHER")),
                    dict(issuedAt=1, expiresAt=2)]:
        wire(port, quote, sign(root, dict(ticket, **changes)), 403)
    assert (root / "merchant.jsonl").read_bytes() == original
    print("MATCH x3; foreign owner, missing/invalid ticket and unauthorized manifest rejected")

    # Simulate a platform that signed and dispatched a call but failed to record the attempt.
    ticket = dict(sample_ticket(), taskId=task)
    signed = sign(root, ticket)
    first = wire(port, quote, signed)
    receipt = json.loads(b64decode(json.loads(first)["merchantReceipt"]["payload"]))
    assert receipt["ticketDigest"] == sha256(b64decode(json.loads(signed)["payload"])).hexdigest()
    assert receipt["requestDigest"] == ticket["requestDigest"] and receipt["attemptId"] == ticket["attemptId"]
    assert first == wire(port, quote, signed)
    wire(port, quote, sign(root, dict(ticket, startHash="c"*64)), 409)
    merchant.restart()
    assert first == wire(port, quote, signed)
    rows = reconcile(path)
    extra = [row for row in rows if row["status"] == "PLATFORM_MISSING"]
    assert len(rows) == 4 and len(extra) == 1
    assert extra[0]["attemptId"] == ticket["attemptId"] and extra[0]["merchantCount"] == 3
    print("PLATFORM_MISSING x1; three identical receipts across restart, count=3")

    stop(merchant.process)
    try:
        reconcile(path)
    except urllib.error.HTTPError as error:
        assert error.code == 502
    else:
        raise AssertionError("Unreachable merchant reported a successful reconciliation")
    print("Merchant offline: 502 instead of a fabricated empty list")

    # Point the same test identity at a fresh empty file, leaving the original log intact.
    merchant.restart("empty.jsonl")
    absent = reconcile(path)
    assert len(absent) == 3 and all(r["status"] == "MERCHANT_MISSING" and r["merchantCount"] == 0 for r in absent)
    merchant.restart()
    assert reconcile(path) == rows
    print("MERCHANT_MISSING x3; original journal restored, graph unchanged")


def write_failure(merchant):
    name = "interrupted.jsonl"
    merchant.restart(name, fail_write=True)
    body = sign(merchant.root, sample_ticket())
    wire(merchant.port, "/v1/quotes", body, 503)
    wire(merchant.port, "/healthz", expected=503)
    wire(merchant.port, "/v1/quotes", body, 503)
    damaged = (merchant.root / name).read_bytes()
    assert len(damaged) == 256
    merchant.restart(name)
    assert (merchant.root / name).read_bytes() == b""
    assert any(p.read_bytes() == damaged for p in merchant.root.glob(name + ".*") if p.is_file())
    wire(merchant.port, "/v1/quotes", sign(merchant.root, sample_ticket()))
    print("Partial write: 503 until restart, original saved and new quote accepted")
