"""Use real call tickets and signed envelopes to exercise settlement evidence."""
from base64 import b64decode
import json
import time
from uuid import uuid4

from scripts.trace.backward_trace import trace
from scripts.trace.authorization_history import context
from scripts.integration.wire60 import PURCHASE, digest, exchange, sign, stop, verified


def attempts(payment, different):
    view = payment.user.api()
    calls = [e for e in view["events"] if e["eventType"] == "ACCEPT" and e["action"] == "EXEC_PAY"]
    receipt, = [e for e in view["events"] if e["eventType"] == "EXEC_RESULT" and e["action"] == "EXEC_PAY"]
    assert len(calls) == (32 if different else 1)
    proposal = next(e for e in view["events"] if e["id"] == payment.target["id"])
    assert proposal["application"]["executionCallEventIds"] == [e["id"] for e in calls]
    assert proposal["application"]["receiptEventId"] == receipt["id"]
    for call in calls:
        assert call["state"] == ("EXECUTED" if call["attemptId"] == receipt["attemptId"] else "REQUEST_RECEIPTED")
        assert call["id"] not in view["gaps"]
    graph = trace(payment.s, payment.user.browser, view, receipt["id"])
    assert [c["attemptId"] for c in calls if c["id"] in graph["ancestorEventIds"]] == [receipt["attemptId"]]


def earlier_verdict(payment, rotate=False):
    s, user = payment.s, payment.user
    merchant = s.identities / "Merchant"

    def post(kind, path, data, expected=200):
        return exchange(s.evidence, "/v1/evidence/" + path, sign(merchant, data, kind), expected=expected)

    def register():
        ticket = b64decode(json.loads(payment.register())["ticket"])
        t = verified(s.platform, "call-ticket", ticket)
        return dict(taskId=user.id, attemptId=t["attemptId"], requestId=payment.target["id"],
                    ticketDigest=digest(ticket), requestDigest=t["requestDigest"])

    def ask(data):
        return post("conclusion-request", "conclusions", data | dict(nonce=str(uuid4())))

    if not rotate:
        from scripts.trace.drift_analysis import mismatched_execution
        mismatched_execution(payment, ask)
    query, other = register(), register()
    first, second, unrelated = ask(query), ask(query), ask(other)
    c = verified(s.platform, "conclusion", first)
    assert c["value"] == verified(s.platform, "conclusion", second)["value"] == "TRUSTED"
    assert digest(first) != digest(second)
    user.api("/revoke", dict(version=1))
    last = ask(query)
    assert verified(s.platform, "conclusion", last)["reasonCode"] == "REVOKED"
    view = user.api()
    same = [e for e in view["events"] if e["attemptId"] == query["attemptId"]]
    call, = [e for e in same if e["eventType"] == "ACCEPT"]
    v1, v2, v3 = [e for e in same if e["eventType"] == "VERDICT"]
    assert call["state"] == "AWAITING_RECEIPT" and call["id"] in view["gaps"]
    assert not view["proposals"][1]["executed"]
    graph = trace(s, user.browser, view, v3["id"])
    assert dict(eventId=call["id"], reason="AWAITING_RECEIPT") in graph["gaps"]
    assert not any(r["kind"] == "EXECUTION_BASIS" and r["source"] in {v1["id"], v2["id"], v3["id"]}
                   for r in graph["relations"])

    proof = query | dict(action=c["action"], authorizationId=c["authorizationId"], authorizationVersion=1,
                         parameters=payment.target["content"], executionId=str(uuid4()), executedAt=c["issuedAt"],
                         conclusionDigest=digest(first))
    # Valid signatures on deliberately inconsistent claims must not be enough.
    for change in [dict(conclusionDigest=digest(unrelated)), dict(conclusionDigest=digest(last)),
                   dict(conclusionDigest=digest(b64decode(json.loads(first)["payload"]))),
                   dict(conclusionDigest="a"*64), dict(executedAt=c["issuedAt"]-1),
                   dict(executedAt=c["expiresAt"]), dict(authorizationId=str(uuid4())),
                   dict(authorizationVersion=2), dict(parameters={}), dict(action="OTHER"),
                   dict(requestId=view["proposals"][0]["id"])]:
        post("execution-receipt", "executions", proof | change, 403)
    time.sleep(max(0, (c["expiresAt"]-time.time()*1000+10)/1000))
    assert user.api() == view
    if rotate:
        user.launch(user.api("/requests", dict(originalRequest=PURCHASE.replace("500","600"))),200)
        latest=user.api()["declarations"][-1]
        user.api("/confirm", dict(version=2, declarationDigest=latest["digest"]))
        assert user.api()["version"]==2
    ack = post("execution-receipt", "executions", proof)
    receipt = verified(s.platform, "execution-ack", ack)["eventId"]
    after = user.api()
    if rotate:
        post("execution-receipt","executions",proof | dict(executionId=str(uuid4())),409)
        after=user.api()
        old,new=after["authorizationHistory"]
        conflict, = [e for e in after["events"] if e["eventType"]=="CONFLICT"]
        assert not after["revoked"] and not after["proposals"]
        assert conflict["id"] in old["conflictEventIds"] and not new["conflictEventIds"]
        assert conflict["effectiveAuthorizationVersion"]==1 and context(user,after,conflict)["authorizationVersion"]==1
        assert receipt in old["receiptEventIds"] and not new["receiptEventIds"]
    else:
        assert after["revoked"] and after["proposals"][1]["assessment"]["reasonCode"] == "REVOKED"
    row=next(e for e in after["events"] if e["id"]==receipt)
    assert row["receivedAfterRevocation"]
    assert row["reportedExecutionRelativeToRevocation"] in ("BEFORE","SAME_MILLISECOND")
    assert row["afterRevocation"] and row["at"] >= after["authorizationHistory"][0]["revokedAt"] >= row["executedAt"]
    assert context(user,after,row)["authorizationVersion"]==1
    assert context(user,after,v1)["receiptEventId"]==receipt
    assert all(context(user,after,q)["receiptEventId"] is None for q in (v2,v3))
    assert context(user,after,row)["verdictEventId"]==v1["id"]
    assert next(e for e in after["events"] if e["id"]==query["requestId"])["latestVerdictEventId"]==v3["id"]
    graph = trace(s, user.browser, after, receipt)
    assert v1["id"] in graph["ancestorEventIds"] and not graph["gaps"]
    assert {v2["id"], v3["id"]} <= set(graph["supportingEventIds"])
    assert all(e["id"] in graph["sideBranchEventIds"] for e in after["events"] if e["attemptId"] == other["attemptId"])
    assert next(e for e in after["events"] if e["id"] == receipt)["executionBinding"]["conclusionDigest"] == digest(first)
    if rotate: print("Late v1 receipt and conflict remain with v1 after v2 authorization",flush=True)
    print("Earlier TRUSTED, later TRUSTED and REVOKED, outstanding receipt, 11 refusals and late delivery passed", flush=True)
    return receipt


def restart_read_only(s):
    """Stop every peer. Give the new JVM a directory with only its verification key."""
    for name, process in s.peers.items():
        if name not in ("Platform", "Business", "Trace"):
            stop(process)
    platform = s.apps["Platform"]
    public = s.state / "verification"
    public.mkdir()
    (public / "platform.pub").write_bytes((s.platform / "platform.pub").read_bytes())
    platform.command[platform.command.index(f"--agenttrust.keys={s.platform}")] = f"--agenttrust.keys={public}"
    platform.command.remove("--agenttrust.evidence.enabled=true")
    platform.command.extend(["--agenttrust.verify-only=true", "--spring.flyway.enabled=false",
                             "--spring.datasource.hikari.read-only=true"])
    s.restart("Platform")


def replay_purchase(user):
    s = user.stack
    before = user.api()
    receipts = [e for e in before["events"] if e["eventType"] == "EXEC_RESULT"]
    payment = receipts[-1]["id"]
    original = trace(s, user.browser, before, payment)
    user.api("/revoke", dict(version=1))
    revoked = user.api()
    assert revoked["revoked"] and receipts == [e for e in revoked["events"] if e["eventType"] == "EXEC_RESULT"]
    after = trace(s, user.browser, revoked, payment)
    assert original["ancestorEventIds"] == after["ancestorEventIds"]
    # Check the actual PostgreSQL reply bytes, independently of the report.
    for receipt in receipts:
        b = receipt["executionBinding"]
        row = s.sql(f"""select encode(v.signed_reply,'hex'),p.history_hash
                      from execution_events v join execution_events p
                      on p.task_id=v.task_id and p.event_no=v.event_no-1
                      where v.task_id='{user.id}' and v.id='{b["verdictEventId"]}'""")
        raw_hex, prefix = row.split("|")
        raw = bytes.fromhex(raw_hex)
        assert digest(raw) == b["conclusionDigest"]
        assert verified(s.platform, "conclusion", raw)["historyHash"] == prefix != revoked["integrity"]["historyHash"]

    def state():
        return (s.sql(f"select count(*),string_agg(signature,',' order by event_no) from execution_events where task_id='{user.id}'"),
                digest((s.state / "Merchant-executions.jsonl").read_bytes()))

    baseline = state()
    restart_read_only(s)
    assert user.api() == revoked and trace(s, user.browser, revoked, payment) == after
    assert state() == baseline
    print("Revoked purchase: both signed bases, signatures, ledger and trace unchanged on an offline read-only JVM")
