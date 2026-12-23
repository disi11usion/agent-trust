"""Duplicate payment and event-reservation checks against real signed registrations."""
from base64 import b64decode
from concurrent.futures import ThreadPoolExecutor
from http.client import HTTPConnection
import json
from threading import Barrier, Event
from uuid import uuid4

from search_fixture import sign
from settlement_relay import relay
from settlement_support import EXECUTIONS, MERCHANT, Payment, digest, post, verified


def duplicates(s, different):
    p = Payment(s)
    calls = [p.register() for _ in range(32)] if different else [p.register()] * 32
    assert len({c["ticket"] for c in calls}) == (32 if different else 1)
    for call in calls:
        ticket = verified(s.root, "call-ticket", b64decode(call["ticket"]))
        assert ticket["upstream"] == [p.target] and ticket["inScope"]
    barrier = Barrier(32)

    def worker(call):
        conn = HTTPConnection("127.0.0.1", s.merchant.port, timeout=12)
        try:
            conn.connect()
            port = conn.sock.getsockname()[1]
            barrier.wait(timeout=10)
            conn.request("POST", MERCHANT, json.dumps(call).encode(), {"Content-Type": "application/json"})
            with conn.getresponse() as response:
                return port, response.status, response.read()
        finally:
            conn.close()

    with ThreadPoolExecutor(max_workers=32) as pool:
        results = list(pool.map(worker, calls))
    assert len({port for port, _, _ in results}) == 32
    assert all(status == 200 for _, status, _ in results), [status for _, status, _ in results]
    answers = [json.loads(raw) for _, _, raw in results]
    assert all(a["status"] == "EXECUTED" for a in answers), [a["status"] for a in answers]
    assert all(a == answers[0] for a in answers)
    answer = answers[0]
    assert answer["ticket"] in {c["ticket"] for c in calls}
    assert p.count("settlement_conclusions") == 1
    verdict, = [e for e in p.graph()["events"] if e["eventType"] == "VERDICT" and e["action"] == "PAY"]
    assert verdict["output"]["value"] == "TRUSTED"
    raw = p.committed()
    assert raw == b64decode(answer["execution"])
    ack = verified(s.root, "execution-ack", b64decode(answer["receipt"]))
    assert ack["receiptDigest"] == digest(raw)
    assert ack["requestId"] == p.target and ack["executionId"] == p.status()["executionId"]
    assert p.issue() == dict(completed=True, executionId=ack["executionId"])
    print(f"32/32 payments ({'distinct tickets' if different else 'one ticket'}), one verdict and receipt", flush=True)


def capacity(s):
    p = Payment(s)
    before = len(p.graph()["events"])
    # Each registration adds DELEGATE and ACCEPT. No direct SQL edits to signed history.
    for _ in range((253 - before) // 2):
        call = p.register()
    count = len(p.graph()["events"])
    assert count in (252, 253), count
    status, body = post(s.merchant.port, MERCHANT, call)
    if status == 200:
        denial = json.loads(body)
        assert denial["status"] == "DENIED"
        assert verified(s.root, "conclusion", b64decode(denial["conclusion"]))["value"] != "TRUSTED"
    else:
        assert status in (429, 502, 503), status
        assert s.sql("SELECT count(*) FROM evidence_rejections WHERE reason='EVENT_LIMIT'") != "0"
    p.check_ledger(0)
    assert p.count("settlement_executions") == 0
    assert all(e["output"]["value"] != "TRUSTED" for e in p.graph()["events"]
               if e["eventType"] == "VERDICT" and e["action"] == "PAY")
    p.user.api("/revoke", {"version": 1})
    assert p.graph()["events"][-1]["eventType"] == "REVOKE"
    print(f"Capacity at {count} events: no TRUSTED, no payment, revocation preserved", flush=True)

    reserved_receipt(s)


def reserved_receipt(s):
    p = Payment(s)
    release = Event()

    def delay(path, raw):
        if path == EXECUTIONS and not release.is_set():
            if verified(s.root / "merchant", "execution-receipt", raw)["requestId"] == p.target:
                return 503, b""

    with relay(s, delay):
        before = len(p.graph()["events"])
        for _ in range((250 - before) // 2):
            call = p.register()
        assert len(p.graph()["events"]) == 250
        result = p.execute(call)
        assert result["status"] == "PENDING" and result["receipt"] is None
        conclusion = verified(s.root, "conclusion", b64decode(result["conclusion"]))
        assert conclusion["requestId"] == p.target and conclusion["value"] == "TRUSTED"
        original = p.check_ledger(1)
        assert original == b64decode(result["execution"])
        assert p.count("settlement_executions") == 0 and p.count("settlement_conclusions") == 1
        assert len(p.graph()["events"]) == 251 and p.status()["state"] == "AWAITING_RECEIPT"

        # A second registration would fit at 253 without the reserved receipt.
        intent = dict(taskId=p.user.id, attemptId=str(uuid4()), callee="Merchant", action="EXEC_PAY",
                      parameters=[p.grant["parameters"]], upstream=[p.target], retryOf=None,
                      mandate=p.permit["mandate"])
        raw = sign(s.root / "Orchestrator", intent, "call-intent")
        status, body = post(s.evidence, "/v1/evidence/calls", raw)
        assert status == 429 and json.loads(body)["reason"] == "EVENT_LIMIT", status
        assert len(p.graph()["events"]) == 251
        p.user.api("/revoke", {"version": 1})
        graph = p.graph()
        assert len(graph["events"]) == 252 and graph["events"][-1]["eventType"] == "REVOKE"
        assert graph["run"]["possiblyExecuted"] and p.count("settlement_executions") == 0
        release.set()
        assert p.committed(revoked=True) == original
        assert len(p.graph()["events"]) == 253
        assert p.user.report(p.target)["execution"]["status"] == "COMMITTED"
        print("TRUSTED at 251, competing registration rejected, revoked then committed at 253", flush=True)
