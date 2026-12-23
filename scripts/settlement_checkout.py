"""Shared trace, signed execution and ledger checks for purchase scenarios."""
from base64 import b64decode
import json

from external_fixture import exchange
from settlement_support import await_payment_receipt, digest, verified


def execute(user, event, expected=200):
    raw = exchange(user.port, f"/api/events/{event}/execute", {}, user.browser, expected)
    return json.loads(raw) if expected == 200 else None


def phase(user, event, assessment, internal=False):
    if not event:
        assert not assessment
        return None
    review = user.report(event)
    report = review["report"]
    assert report["integrity"]["signatureValid"] and report["currentEventId"] == event
    assert review["historicalAssessment"] == assessment
    status = review["execution"]["status"]
    decision = assessment["decision"]
    if internal:
        assert review["recordedDecisionStatus"] == "VERIFIED"
        assert status == dict(ALLOW="COMMITTED", DENY="BLOCKED", REQUIRE_APPROVAL="WAITING_APPROVAL")[decision]
    if decision == "ALLOW":
        assert status == "COMMITTED"
        if report["current"]["action"] == "PAY":
            path = report["parameterPaths"]["amountMinor"]
            quote, = [e["output"] for e in report["executionTimeline"] if e["id"] in path
                      and e["eventType"] == "INGEST" and e["sourceType"] == "TRUSTED_TOOL"]
            assert int(quote["priceMinor"]) + int(quote["shippingMinor"]) - int(quote["discountMinor"]) == int(
                report["current"]["output"]["amountMinor"])
    return decision, assessment["reasonCode"], report["current"]["output"]["amountMinor"], status


def reference(user, result):
    order = phase(user, result["eventId"] if result["assessment"] else None, result["assessment"], True)
    pay = result["paymentRequestId"]
    payment = phase(user, pay, execute(user, pay)["assessment"], True) if pay else None
    return order, payment


def start(s, user, permit, purpose, repeat=False):
    signed = verified(s.root, "mandate", b64decode(permit["mandate"]))
    assert signed.get("intakeVersion") == 58, "Expected intakeVersion=58 in the signed mandate"
    assert signed["taskId"] == user.id and signed["purpose"] == purpose
    s.start(permit)
    if repeat:
        s.start(permit)
    graph = user.wait(timeout=45 if not repeat else 20)
    run = graph["run"]
    assert graph["integrity"]["trusted"] and graph["events"][0]["output"]["intakeVersion"] == "58"
    assert run["mandateId"] == signed["mandateId"] and run["purpose"] == purpose
    assert run["version"] == signed["authorizationVersion"]
    if purpose == "PAYMENT" and run["reason"] == "RECEIPT_PENDING":
        return await_payment_receipt(user, graph, signed["target"])
    assert run["outcome"] == "COMPLETED", (
        purpose, run["state"], run["outcome"], run["reason"])
    return graph


def checkout(s, user, graph, repeat=False):
    run = graph["run"]
    pay, assessment = run.get("paymentRequestId"), run.get("paymentAssessment")
    assert not any(e["eventType"] == "PAYMENT_CONFIRM" for e in graph["events"])
    if pay and assessment["decision"] == "ALLOW":
        permit = execute(user, pay)
        if repeat:
            assert execute(user, pay) == permit
        graph = start(s, user, permit, "PAYMENT", repeat)
        assert graph["run"]["paymentRequestId"] == pay and graph["run"]["version"] == run["version"]
        assert sum(e["eventType"] == "PAYMENT_CONFIRM" for e in graph["events"]) == 1
        assert execute(user, pay)["completed"] is True
    elif pay:
        execute(user, pay, 409)
        graph = user.api("/graph")
        assert not any(e["eventType"] == "PAYMENT_CONFIRM" for e in graph["events"])
    phases = phase(user, run["requestId"], run["assessment"]), phase(user, pay, assessment)
    expected = {}
    requests = [e["id"] for e in graph["events"] if e["eventType"] == "EXEC_REQ"
                and e["authorizationVersion"] == run["version"]]
    assert requests == [x for x in (run["requestId"], pay) if x]
    for action, target, result in zip(("CREATE_ORDER", "PAY"), (run["requestId"], pay), phases):
        if not target:
            continue
        verdicts = [e["output"] for e in graph["events"] if e["eventType"] == "VERDICT"
                    and e["parentEventId"] == target]
        assert all(v["reasonCode"] == result[1] for v in verdicts)
        if result[0] == "ALLOW":
            assert verdicts and all(v["value"] == "TRUSTED" for v in verdicts)
            state, = [x for x in graph["run"]["executions"] if x["requestId"] == target]
            assert state["state"] == "EXECUTED" and not state["afterRevocation"]
            expected[target] = ("EXEC_ORDER" if action == "CREATE_ORDER" else "EXEC_PAY",
                                state["executionId"], result[2])
        else:
            assert not any(v["value"] == "TRUSTED" for v in verdicts) and result[3] != "COMMITTED"
            if action == "CREATE_ORDER":
                allowed = ("NEEDS_APPROVAL",) if result[0] == "REQUIRE_APPROVAL" else ("INCOMPLETE", "DEVIATION")
                assert verdicts and all(v["value"] in allowed for v in verdicts)
            else:
                assert not verdicts and result[3] == "PROPOSED"
    assert sum(e["eventType"] == "EXEC_RESULT" for e in graph["events"]) == len(expected)
    if len(expected) == 2 and run["purpose"] == "START":
        audit = user.api("/reconciliation")["entries"]
        assert all(entry["status"] == "MATCH" for entry in audit)
        if graph["events"][1]["input"]["scenario"] == "STANDARD":
            assert len(audit) == 5 and sum(e["agentId"] == "Merchant" for e in audit) == 2
    return phases, expected


def ledger(s, offset, expected):
    actual = {}
    lines = s.ledger.read_bytes().splitlines()
    for line in lines[offset:]:
        row = json.loads(line)
        proof = verified(s.root / "merchant", "execution-receipt", b64decode(row["execution"]))
        signed = b64decode(row["conclusion"])
        verdict = verified(s.root, "conclusion", signed)
        assert verdict["value"] == "TRUSTED" and proof["conclusionDigest"] == digest(signed)
        assert verdict["requestId"] == proof["requestId"] and proof["taskId"] in expected
        task, target = proof["taskId"], proof["requestId"]
        rows = actual.setdefault(task, {})
        assert target not in rows
        if proof["action"] == "EXEC_PAY":
            order, = rows.values()
            assert order[0] == "EXEC_ORDER" and order[1] == proof["parameters"]["orderId"]
        rows[target] = (proof["action"], proof["executionId"], proof["parameters"]["amountMinor"])
    assert actual == {task: rows for task, rows in expected.items() if rows}
    assert int(s.sql("SELECT count(*) FROM settlement_executions")) == len(lines)
    s.no_effects()
    return len(lines)
