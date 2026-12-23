"""Revocation order, delayed observations, real permit expiry and lock-free network waits."""
from base64 import b64decode
from concurrent.futures import ThreadPoolExecutor
import json
import signal
from threading import Event
import time

from external_fixture import exchange
from settlement_relay import relay
from settlement_support import CONCLUSIONS, EXECUTIONS, MERCHANT, Payment, await_payment_receipt, post, verified


def idle(s):
    metrics = json.loads(exchange(s.api, "/actuator/metrics/hikaricp.connections.active"))
    assert metrics["measurements"] and sum(x["value"] for x in metrics["measurements"]) == 0, metrics


def paused_manifest(s, p):
    with ThreadPoolExecutor(1) as pool:
        s.merchant.process.send_signal(signal.SIGSTOP)
        try:
            job = pool.submit(p.user.api, "/reconciliation")
            time.sleep(.25)
            assert not job.done()
            idle(s)
        finally:
            s.merchant.process.send_signal(signal.SIGCONT)
        assert all(row["status"] == "MATCH" for row in job.result()["entries"])


def revoke_first(s):
    p = Payment(s)
    call = p.register()
    p.user.api("/revoke", {"version": 1})
    code, body = post(s.merchant.port, MERCHANT, call)
    if code == 200:
        settlement = json.loads(body)
        assert settlement["status"] == "DENIED"
        assert verified(s.root, "conclusion", b64decode(settlement["conclusion"]))["value"] == "DEVIATION"
    else:
        assert code == 502, code
    p.check_ledger(0)
    assert p.count("settlement_executions") == 0
    assert not any(e["output"]["value"] == "TRUSTED" for e in p.graph()["events"]
                   if e["eventType"] == "VERDICT" and e["action"] == "PAY")
    print("Revocation before query: no trusted verdict and no payment", flush=True)


def revoke_second(s):
    p = Payment(s)
    paused_manifest(s, p)
    call = p.register()
    granted, release, reporting, fail, deliver = (Event() for _ in range(5))

    def hold(path, raw):
        if path == CONCLUSIONS:
            response = exchange(s.evidence, path, raw)
            answer = verified(s.root, "conclusion", response)
            assert answer["requestId"] == p.target and answer["value"] == "TRUSTED"
            granted.set()
            assert release.wait(4)
            return 200, response
        if verified(s.root / "merchant", "execution-receipt", raw)["requestId"] == p.target:
            reporting.set()
            assert fail.wait(4)
            if not deliver.is_set():
                return 503, b""

    with relay(s, hold), ThreadPoolExecutor(1) as pool:
        job = pool.submit(p.execute, call)
        try:
            assert granted.wait(5)
            # An authenticated manifest must acquire the ledger mutex to read the execution rows.
            assert len(p.user.api("/reconciliation")["entries"]) == 4
            assert not job.done()
            idle(s)
            p.user.api("/revoke", {"version": 1})
            assert p.graph()["run"]["possiblyExecuted"]
            release.set()
            assert reporting.wait(5)
            rows = p.user.api("/reconciliation")["entries"]
            assert sum(e["status"] == "PLATFORM_MISSING" for e in rows) == 1
            assert not job.done()
            idle(s)
        finally:
            release.set()
            fail.set()
        assert job.result()["status"] == "PENDING"
        time.sleep(2.1)
        assert p.status()["state"] == "AWAITING_RECEIPT" and p.graph()["run"]["possiblyExecuted"]
        deliver.set()
        p.committed(revoked=True)
        assert not p.graph()["run"]["possiblyExecuted"]
    print("Revocation after TRUSTED: lock-free query/report, idle pool, late post-revocation payment", flush=True)


def expiry(s):
    paid, silent = Payment(s), Payment(s)
    sent, released = [], Event()

    def delay(path, raw):
        if path == EXECUTIONS and verified(s.root / "merchant", "execution-receipt", raw)["requestId"] == paid.target:
            sent.append(raw)
            if not released.is_set():
                return 503, b""

    with relay(s, delay):
        pending = paid.execute(paid.register())
        assert pending["status"] == "PENDING" and pending["receipt"] is None
        paid.end()
        assert paid.graph()["run"]["state"] == "ENDED"
        assert paid.status()["state"] == "AWAITING_RECEIPT"
        abandoned = silent.register()
        attempt = verified(s.root, "call-ticket", b64decode(abandoned["ticket"]))["attemptId"]
        expiry_at = max(p.grant["expiresAt"] for p in (paid, silent))
        print("Waiting for both real payment permits to expire", flush=True)
        time.sleep(max(0, expiry_at / 1000 - time.time() + .2))
        assert len(sent) > 1 and len(set(sent)) == 1
        assert silent.graph()["run"]["state"] == "INTERRUPTED"
        assert silent.graph()["run"]["callStates"][attempt] in ("UNKNOWN", "PENDING")
        assert paid.count("settlement_executions") == 0
        for p in (paid, silent):
            previous = p.grant
            p.renew()
            assert p.grant["mandateId"] != previous["mandateId"]
            assert p.grant["authorizationId"] == previous["authorizationId"]
            assert p.issue() == p.permit
            confirms = [e for e in p.graph()["events"] if e["eventType"] == "PAYMENT_CONFIRM"]
            assert len(confirms) == 2 and all(e["sourceType"] == "USER_CONFIRMED" for e in confirms)
        again = paid.execute(paid.register())
        assert again["execution"] == pending["execution"] and again["status"] == "PENDING"
        released.set()
        s.start(silent.permit)
        assert silent.user.wait()["run"]["outcome"] == "COMPLETED"
        silent.committed()
        assert paid.check_ledger(1) == b64decode(pending["execution"])
    # A restart must retry the original bytes even if the backoff has not elapsed.
    assert paid.committed() == sent[0]
    for p in (paid, silent):
        assert p.count("settlement_conclusions") == 1
        assert p.issue()["completed"]
    print("Expired ended and silent runs reconfirmed, one payment each, late original receipt preserved", flush=True)


def pending_run(s):
    """Make the orchestrator finish before the merchant can deliver its payment receipt."""
    p = Payment(s)
    sent, released = [], Event()

    def delay(path, raw):
        if path == EXECUTIONS and verified(s.root / "merchant", "execution-receipt", raw)["requestId"] == p.target:
            sent.append(raw)
            if not released.is_set():
                return 503, b""

    with relay(s, delay):
        s.start(p.permit)
        graph = p.user.wait()
        assert p.status()["state"] == "AWAITING_RECEIPT"
        assert p.check_ledger(1) == sent[0] and p.count("settlement_executions") == 0
        released.set()
        settled = await_payment_receipt(p.user, graph, p.target)
        assert settled["run"]["outcome"] == "FAILED"
        assert p.committed() == sent[0] and len(sent) > 1 and len(set(sent)) == 1
        assert p.count("settlement_conclusions") == 1 and p.issue()["completed"]
    print("Pending declaration preserved, one signed payment reconciled after run end", flush=True)
