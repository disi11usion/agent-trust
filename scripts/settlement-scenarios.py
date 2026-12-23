"""Real independent payment calls, including concurrent TCP clients and crash barriers."""
from base64 import b64decode, b64encode
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256
from http.client import HTTPConnection, RemoteDisconnected
import json
import signal
import subprocess
import sys
from threading import Barrier
import time
from uuid import uuid4

from external_fixture import exchange
from manifest_test import running
from scenarios60 import User, scenario, PURCHASES, MEETINGS
from search_fixture import sign
from settlement_support import verified


def concurrent(port, path, bodies):
    gate = Barrier(len(bodies))

    def worker(raw):
        c = HTTPConnection("127.0.0.1", port, timeout=20)
        try:
            c.connect()
            local = c.sock.getsockname()[1]
            gate.wait(timeout=10)
            c.request("POST", path, raw, {"Content-Type": "application/json"})
            with c.getresponse() as response:
                return local, response.status, response.read()
        finally:
            c.close()

    with ThreadPoolExecutor(len(bodies)) as pool:
        results = list(pool.map(worker, bodies))
    assert len({local for local, _, _ in results}) == len(bodies)
    assert all(status == 200 for _, status, _ in results), [s for _, s, _ in results]
    assert len({body for _, _, body in results}) == 1
    return results[0][2]


class Payment:
    def __init__(self, s):
        self.s = s
        self.user = u = User(s)
        u.launch(u.confirm())
        self.target = u.wait()["proposals"][1]
        self.permit = u.again(self.target)["mandate"]
        self.port = s.apps["Merchant"].port

    def register(self, copies=1):
        intent = dict(taskId=self.user.id, attemptId=str(uuid4()), mandate=self.permit, callee="Merchant",
                      action="EXEC_PAY", parameters={}, retryOf=None,
                      inputs=[dict(event=self.target["id"], fields=self.target["content"])])
        raw = sign(self.s.identities / "Orchestrator", intent, "call-intent")
        ticket = concurrent(self.s.evidence, "/v1/evidence/calls", [raw] * copies)
        assert verified(self.s.platform, "call-ticket", ticket)["inScope"]
        assert self.s.sql(f"select count(*) from execution_events where attempt_id='{intent['attemptId']}'") == "2"
        return json.dumps(dict(ticket=b64encode(ticket).decode(), parameters=[self.target["content"]])).encode()

    def committed(self):
        for _ in range(80):
            events = self.user.api()["events"]
            receipts = [e for e in events if e["eventType"] == "EXEC_RESULT"]
            if len(receipts) == 2:
                break
            time.sleep(.1)
        assert [e["action"] for e in receipts] == ["EXEC_ORDER", "EXEC_PAY"]
        rows = []
        for row in (self.s.state / "Merchant-executions.jsonl").read_bytes().splitlines():
            raw = b64decode(json.loads(row)["execution"])
            x = verified(self.s.identities / "Merchant", "execution-receipt", raw)
            if x["taskId"] == self.user.id:
                rows.append((x, raw))
        assert len(rows) == 2 and [x["executionId"] for x, _ in rows] == [
            e["content"]["executionId"] for e in receipts]
        return rows[1][1]


def duplicates(s, different):
    payment = Payment(s)
    bodies = [payment.register(8)]
    bodies = bodies + [payment.register() for _ in range(31)] if different else bodies * 32
    assert len(set(bodies)) == (32 if different else 1)
    answer = json.loads(concurrent(payment.port, "/v1/execute", bodies))
    assert answer["status"] == "EXECUTED"
    raw = payment.committed()
    assert b64decode(answer["execution"]) == raw
    ack = verified(s.platform, "execution-ack", b64decode(answer["receipt"]))
    assert ack["receiptDigest"] == sha256(raw).hexdigest() and ack["requestId"] == payment.target["id"]
    assert sum(e["eventType"] == "VERDICT" and e["action"] == "EXEC_PAY"
               for e in payment.user.api()["events"]) == 1
    print("8 identical registrations, 32 payments, distinct tickets", different, "one order and payment", flush=True)


def crashes(s):
    subprocess.run(["cargo", "build", "--locked", "--release", "-p", "merchant", "--features",
                    "fault-injection", "--target-dir", "target/faults"], cwd=s.root / "mock-agents", check=True)
    app = s.apps["Merchant"]
    normal = app.command[0]
    for stage in ("before-write", "after-sync", "before-report", "before-ack"):
        p = Payment(s)
        marker = s.state / stage
        app.env.update(E58_MARKER=str(marker), E58_FAULT=stage)
        app.command[0] = normal.parents[1] / "faults/release/merchant"
        s.restart("Merchant")
        body = p.register()
        with ThreadPoolExecutor(1) as pool:
            job = pool.submit(exchange, p.port, "/v1/execute", body)
            for _ in range(150):
                if marker.exists() and marker.read_text() == stage:
                    break
                time.sleep(.05)
            assert marker.exists() and not job.done()
            proc = s.peers["Merchant"]
            proc.kill()
            assert proc.wait(timeout=5) == -signal.SIGKILL
            assert isinstance(job.exception(timeout=5), (RemoteDisconnected, ConnectionError))
        app.command[0] = normal
        del app.env["E58_MARKER"], app.env["E58_FAULT"]
        s.restart("Merchant")
        if stage == "before-write":
            assert not p.user.api()["proposals"][1]["executed"]
            exchange(p.port, "/v1/execute", body)
        proof = p.committed()
        assert proof == b64decode(json.loads(exchange(p.port, "/v1/execute", body))["execution"])
        print("SIGKILL", stage, "recovered original receipt", flush=True)


if __name__ == "__main__":
    mode = sys.argv[1] if len(sys.argv) > 1 else "all"
    assert mode in ("all", "core", "cases", "burst", "crashes")
    with running() as stack:
        if mode in ("cases", "all"):
            for case in PURCHASES:
                scenario(stack, case)
            for case in MEETINGS:
                scenario(stack, case, True)
        if mode in ("core", "all", "burst"):
            for distinct in [False, True]:
                duplicates(stack, distinct)
        if mode in ("crashes", "all"):
            crashes(stack)
