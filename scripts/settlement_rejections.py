"""Distinguish invalid signatures, valid signatures on misbound facts and unavailable evidence."""
from base64 import b64decode, b64encode
import json
import time
from uuid import uuid4

from external_fixture import exchange
from search_fixture import sign
from settlement_relay import relay
from settlement_support import CONCLUSIONS, EXECUTIONS, MERCHANT, Payment, digest, post, verified


def altered_parameters(s):
    for changes in (dict(amountMinor="48601"), dict(payee="B")):
        p = Payment(s)
        call = p.register()
        tampered = dict(call, parameters=[dict(call["parameters"][0], **changes)])
        exchange(s.merchant.port, MERCHANT, tampered, expected=403)
        assert p.count("settlement_conclusions") == 0
        outside = p.register(**changes)
        ticket = verified(s.root, "call-ticket", b64decode(outside["ticket"]))
        assert not ticket["inScope"]
        denial = p.execute(outside)
        assert denial["status"] == "DENIED" and not denial["execution"] and not denial["receipt"]
        decision = verified(s.root, "conclusion", b64decode(denial["conclusion"]))
        assert decision["value"] == "DEVIATION" and decision["attemptId"] == ticket["attemptId"], decision
        drift, = [e for e in p.graph()["events"] if e["eventType"] == "DELEGATE"
                  and e["attemptId"] == ticket["attemptId"]]
        assert drift["input"]["drift"] == "true" and drift["output"]["issuer"] == "Orchestrator"
        assert p.count("settlement_conclusions") == 1 and p.count("settlement_executions") == 0
        p.check_ledger(0)
        print("Orchestrator changed", *changes, decision["reasonCode"], flush=True)


def conclusions(s):
    def intercept(path, raw):
        if path != CONCLUSIONS:
            return
        query = verified(s.root / "merchant", "conclusion-request", raw)
        if query["requestId"] != target:
            return
        seen.append(query["nonce"])
        if mode == "timeout":
            time.sleep(2.5)
            return 503, b""
        genuine = exchange(s.evidence, path, raw)
        if mode == "truncated":
            return 200, genuine[:-8]
        decision = verified(s.root, "conclusion", genuine)
        assert decision["value"] == "TRUSTED", decision
        if mode == "forged":
            return 200, sign(s.root / "PaymentAgent", decision, "conclusion")
        if mode == "expired":
            decision = dict(decision, expiresAt=decision["issuedAt"] + 1)
            time.sleep(.01)
        else:
            decision = dict(decision, **{mode: "EXEC_ORDER" if mode == "action" else str(uuid4())})
        return 200, sign(s.root, decision, "conclusion")

    target = None
    with relay(s, intercept):
        for mode in ("forged", "nonce", "taskId", "action", "requestId", "expired", "truncated", "timeout"):
            p = Payment(s)
            target, seen = p.target, []
            call = p.register()
            status, _ = post(s.merchant.port, MERCHANT, call)
            assert 400 <= status < 600, (mode, status)
            assert 1 <= len(seen) <= (2 if mode == "expired" else 1) and len(set(seen)) == len(seen)
            p.check_ledger(0)
            assert p.count("settlement_executions") == 0
            print(mode, status, "queries", len(seen), flush=True)
        time.sleep(1.1)  # Let the delayed reply finish before stopping the relay.


def reject(s, raw):
    status, _ = post(s.evidence, EXECUTIONS, raw)
    assert status in (400, 401, 403, 409, 410), status
    assert s.sql("SELECT count(*) FROM evidence_rejections WHERE "
                 f"sha256(raw_body)=decode('{digest(raw)}','hex')") == "1"


def receipts(s):
    p = Payment(s)
    call = p.register()
    ticket = verified(s.root, "call-ticket", b64decode(call["ticket"]))
    merchant = s.root / "merchant"
    # Sign an otherwise consistent execution referring to a conclusion that was never issued.
    no_decision = {k: ticket[k] for k in ("taskId", "attemptId", "authorizationId",
                                          "authorizationVersion", "action", "requestDigest")}
    no_decision.update(conclusionDigest="0" * 64, requestId=p.target, executionId=str(uuid4()),
                       ticketDigest=digest(b64decode(call["ticket"])), executedAt=ticket["issuedAt"],
                       parameters=call["parameters"][0])
    reject(s, sign(merchant, no_decision, "execution-receipt"))
    assert p.count("settlement_executions") == 0 and p.status()["state"] != "EXECUTED"

    def isolate(path, raw):
        if path == EXECUTIONS and verified(merchant, "execution-receipt", raw)["requestId"] == p.target:
            return 503, b""

    with relay(s, isolate):
        pending = p.execute(call)
        assert pending["status"] == "PENDING" and pending["receipt"] is None
        original = p.check_ledger(1)
        assert original == b64decode(pending["execution"])
        received = verified(merchant, "execution-receipt", original)
        conclusion = verified(s.root, "conclusion", b64decode(pending["conclusion"]))
        assert conclusion["value"] == "TRUSTED"
        corrupt = dict(json.loads(original), signature=b64encode(bytes(64)).decode())
        reject(s, json.dumps(corrupt).encode())
        for changes in (dict(parameters=dict(received["parameters"], amountMinor="48601")),
                        dict(conclusionDigest="f" * 64), dict(executedAt=conclusion["expiresAt"])):
            reject(s, sign(merchant, dict(received, **changes), "execution-receipt"))
        assert p.count("settlement_executions") == 0 and p.status()["state"] != "EXECUTED"
        missing, = [e for e in p.user.api("/reconciliation")["entries"] if e["status"] == "PLATFORM_MISSING"]
        assert missing["agentId"] == "Merchant" and missing["attemptId"] == received["attemptId"]
        ack = exchange(s.evidence, EXECUTIONS, original)
        assert exchange(s.evidence, EXECUTIONS, original) == ack
        assert verified(s.root, "execution-ack", ack)["receiptDigest"] == digest(original)
        assert p.committed() == original
        reject(s, sign(merchant, dict(received, executionId=str(uuid4())), "execution-receipt"))
        assert p.count("settlement_executions") == 1
        assert p.status()["state"] == "MISMATCH", p.status()
    print("Unsigned, conflicting, missing conclusion, changed and late execution claims rejected and audited", flush=True)
