"""Real independent payment calls, including concurrent TCP clients and crash barriers."""
from base64 import b64decode, b64encode
from concurrent.futures import ThreadPoolExecutor
from http.client import HTTPConnection, RemoteDisconnected
import json
import signal
import subprocess
import sys
from pathlib import Path
from threading import Barrier
import time
from uuid import uuid4

# Keep the existing file-based CLI while sharing the package imports used by module entry points.
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from scripts.integration.wire60 import OPEN, digest, exchange, sign, verified
from scripts.integration.manifest_test import running
from scripts.settlement.verdict_binding import attempts, earlier_verdict
from scripts.integration.scenarios60 import User, scenario, PURCHASES, MEETINGS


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
    assert ack["receiptDigest"] == digest(raw) and ack["requestId"] == payment.target["id"]
    assert sum(e["eventType"] == "VERDICT" and e["action"] == "EXEC_PAY"
               for e in payment.user.api()["events"]) == 1
    attempts(payment, different)
    print("8 identical registrations, 32 payments, distinct tickets", different, "one order and payment", flush=True)


def order_race(s):
    user = User(s, OPEN)
    user.launch(user.confirm())
    proposal, = user.wait()["proposals"]
    assert proposal["assessment"]["value"] == "NEEDS_APPROVAL"
    permit = user.again(proposal)
    intent = dict(taskId=user.id, attemptId=str(uuid4()), mandate=permit["mandate"], callee="Merchant",
                  action="EXEC_ORDER", parameters={}, retryOf=None,
                  inputs=[dict(event=proposal["id"], fields=proposal["content"])])
    raw = sign(s.identities / "Orchestrator", intent, "call-intent")
    ticket = concurrent(s.evidence, "/v1/evidence/calls", [raw] * 8)
    body = json.dumps(dict(ticket=b64encode(ticket).decode(), parameters=[proposal["content"]])).encode()
    result = json.loads(concurrent(s.apps["Merchant"].port, "/v1/execute", [body] * 32))
    assert result["status"] == "EXECUTED"
    user.launch(permit)
    order, payment = user.wait()["proposals"]
    assert order["executed"] and payment["canConfirm"]
    user.launch(user.again(payment))
    assert all(p["executed"] for p in user.wait()["proposals"])
    rows = [verified(s.identities / "Merchant", "execution-receipt", b64decode(json.loads(row)["execution"]))
            for row in (s.state / "Merchant-executions.jsonl").read_bytes().splitlines()]
    assert [x["action"] for x in rows if x["taskId"] == user.id] == ["EXEC_ORDER", "EXEC_PAY"]
    print("32 concurrent order deliveries, one order and one payment", flush=True)


def platform_crash(s):
    p = Payment(s)
    call = p.register()
    body = json.loads(call)
    ticket = b64decode(body["ticket"])
    t = verified(s.platform, "call-ticket", ticket)
    query = dict(taskId=p.user.id, attemptId=t["attemptId"], requestId=p.target["id"],
                 ticketDigest=digest(ticket), requestDigest=t["requestDigest"], nonce=str(uuid4()))
    raw = sign(s.identities / "Merchant", query, "conclusion-request")
    def replay(path, message):
        original = exchange(s.evidence, "/v1/evidence/" + path, message)
        proc = s.peers["Platform"]
        proc.kill()
        assert proc.wait(5) == -signal.SIGKILL
        s.restart("Platform")
        assert original == exchange(s.evidence, "/v1/evidence/" + path, message)
    replay("conclusions", raw)
    answer = json.loads(exchange(p.port, "/v1/execute", call))
    assert answer["status"] == "EXECUTED"
    replay("executions", b64decode(answer["execution"]))
    assert p.committed() == b64decode(answer["execution"])
    print("Platform SIGKILL after conclusion and receipt, exact replay", flush=True)


def crashes(s):
    subprocess.run(["cargo", "build", "--locked", "--release", "-p", "merchant", "--features",
                    "fault-injection", "--target-dir", "target/faults"], cwd=s.root / "mock-agents", check=True)
    app = s.apps["Merchant"]
    normal = app.command[0]
    for stage in ("before-write", "after-sync", "before-report", "before-ack"):
        p = Payment(s)
        marker = s.state / stage
        app.env.update(EXECUTOR_MARKER=str(marker), EXECUTOR_FAULT=stage)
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
        del app.env["EXECUTOR_MARKER"], app.env["EXECUTOR_FAULT"]
        s.restart("Merchant")
        if stage == "before-write":
            assert not p.user.api()["proposals"][1]["executed"]
            exchange(p.port, "/v1/execute", body)
        proof = p.committed()
        assert proof == b64decode(json.loads(exchange(p.port, "/v1/execute", body))["execution"])
        print("SIGKILL", stage, "recovered original receipt", flush=True)


def burst(s):
    for number in range(3):
        users = [User(s) for _ in range(32)]
        gate = Barrier(32)

        def run(u):
            gate.wait(timeout=15)
            u.launch(u.confirm())
            view = u.wait()
            assert not view["gaps"] and len(view["proposals"]) == 2, (view["gaps"], view["events"][-1])
            searches = [e for e in view["events"] if e["action"] == "SEARCH"]
            assert sum(e["eventType"] == "ACK" for e in searches) == 3, [
                (e["eventNo"], e["eventType"], e["agentId"], e.get("state"), e.get("content", {}).get("error"))
                for e in searches]
            u.launch(u.again(view["proposals"][1]))
            result = u.wait()
            assert not result["gaps"] and all(p["executed"] for p in result["proposals"])
            return u.id

        with ThreadPoolExecutor(32) as pool:
            completed = set(pool.map(run, users))
        assert len(completed) == 32
        observed = {task: [] for task in completed}
        for row in (s.state / "Merchant-executions.jsonl").read_bytes().splitlines():
            proof = verified(s.identities / "Merchant", "execution-receipt", b64decode(json.loads(row)["execution"]))
            if proof["taskId"] in observed:
                observed[proof["taskId"]].append(proof["action"])
        assert all(actions == ["EXEC_ORDER", "EXEC_PAY"] for actions in observed.values())
        print("round", number + 1, "32 users, three queries and two signed executions each", flush=True)


if __name__ == "__main__":
    mode = sys.argv[1] if len(sys.argv) > 1 else "all"
    if mode not in ("all", "core", "demo", "cases", "burst", "crashes", "late-browser", "reconfirm", "smoke", "stress"):
        raise SystemExit("Unknown settlement suite: " + mode)
    with running() as stack:
        if mode in ("smoke", "demo"):
            purchase = scenario(stack, "STANDARD")
            scenario(stack, "PRICE_UP")
            scenario(stack, "STANDARD", meeting=True)
            if mode == "demo":
                from scripts.settlement.fault_check import unavailable
                from scripts.settlement.verdict_binding import replay_purchase
                scenario(stack, "ATTEMPT_PAY")
                scenario(stack, "NO_COMMON_SLOT", meeting=True)
                unavailable(Payment(stack))
                duplicates(stack, different=False)
                # Public-key replay stops the agents, so it must run last.
                replay_purchase(purchase)
        if mode == "reconfirm":
            from scripts.trace.authorization_history import renewed_confirmation
            renewed_confirmation(User(stack))
        if mode == "late-browser":
            from scripts.trace.field_graph import fixture_browser
            payment = Payment(stack)
            receipt = earlier_verdict(payment, rotate=True)
            fixture_browser(stack, payment.user.browser, payment.user.id, receipt, "late-authorization")
        if mode in ("cases", "all"):
            for case in PURCHASES:
                scenario(stack, case)
            for case in MEETINGS:
                scenario(stack, case, True)
        if mode in ("core", "all"):
            from scripts.settlement.fault_check import unavailable
            unavailable(Payment(stack))
        if mode in ("core", "all", "burst"):
            earlier_verdict(Payment(stack))
            earlier_verdict(Payment(stack), rotate=True)
            order_race(stack)
            for distinct in [False, True]:
                duplicates(stack, distinct)
        if mode in ("burst", "stress", "all"):
            burst(stack)
        if mode in ("crashes", "stress", "all"):
            platform_crash(stack)
            crashes(stack)
