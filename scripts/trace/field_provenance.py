"""Check field origins against the actual signed calls, never fixture event numbers."""
import json


def field(event, name):
    return next(f for f in event["lineage"] if f["field"] == name)


def source(kind, event, name, actor=None):
    return dict(kind=kind, eventId=event["id"], agentId=actor or event["messageSigner"], field=name)


def verify_fields(view, scenario, meeting):
    rows = {e["id"]: e for e in view["events"]}
    calls = {e["attemptId"]: e for e in rows.values() if e["eventType"] == "ACCEPT"}
    for e in rows.values():
        for f in e.get("lineage", []):
            p = f["provenance"]
            assert set(p) <= {"kind", "agentId", "eventId", "field"}
            if p["kind"] != "UNRESOLVED":
                root = rows[p["eventId"]]
                assert root["authorizationVersion"] == e["authorizationVersion"]
                assert root["eventNo"] <= e["eventNo"]
            if f["state"] == "MISSING" and f["origin"] == "computed":
                assert p == source("AGENT_COMPUTED", e, f["field"])
                assert any(i["target"] == e["id"] + ":OUTPUT:" + f["field"] and i["reason"].startswith("MISSING_")
                           for i in view["fieldGraph"]["issues"])
            elif f["state"] in ("MISSING", "PARAMETER_DRIFT"):
                assert p["kind"] == "UNRESOLVED"
            if f["origin"] == "external":
                assert p == source("EXTERNAL_UNTRUSTED", e, f["field"])
        if e["eventType"] == "EXEC_RESULT":
            assert field(e, "executionId")["provenance"] == source("AGENT_GENERATED", e, "executionId")
        if e["eventType"] == "RETURN" and e["action"] == "SEARCH":
            call = calls[e["attemptId"]]
            payee, price, total = (field(e, k) for k in ("payee", "priceMinor", "amountMinor"))
            assert payee["state"] == price["state"] == "VERIFIED"
            assert payee["origin"] == "copied" and price["origin"] == "witnessed"
            assert payee["provenance"] == source("CALLER_SUPPLIED", call, "payee")
            assert price["provenance"] == source("SIGNED_WITNESS", e, "priceMinor", "Merchant")
            assert total["provenance"] == source("AGENT_COMPUTED", e, "amountMinor")
            assert total["state"] == "DECLARED" and len(total["sources"]) == 3

    if meeting:
        for e in rows.values():
            if e["eventType"] == "EXEC_RESULT":
                schedule, = [r for r in rows.values() if r["action"] == "SCHEDULE" and r["eventType"] == "RETURN"]
                assert field(e, "start")["provenance"] == source("AGENT_COMPUTED", schedule, "start")
                assert field(e, "attendees")["provenance"] == source("CALLER_SUPPLIED", calls[schedule["attemptId"]], "attendees")
        return

    for e in rows.values():
        if e["eventType"] != "EXEC_RESULT" or e["action"] != "EXEC_PAY":
            continue
        pay = rows[e["executionBinding"]["requestEventId"]]
        order = rows[pay["used"][0]]
        proposal = rows[order["executionBinding"]["requestEventId"]]
        decision = rows[proposal["used"][0]]
        selected = rows[decision["selected"]]
        call = calls[selected["attemptId"]]
        assert field(e, "orderId")["provenance"] == source("AGENT_GENERATED", order, "executionId")
        for step in (decision, proposal, order, pay, e):
            assert field(step, "payee")["provenance"] == source("CALLER_SUPPLIED", call, "payee")
            assert field(step, "amountMinor")["provenance"] == source("AGENT_COMPUTED", selected, "amountMinor")
            # All quotes have the same currency. Only the selected quote can supply it.
            assert field(step, "currency")["provenance"] == source("SIGNED_WITNESS", selected, "currency", "Merchant")
        if scenario == "STANDARD":
            print("Payment", e["eventNo"], "payee", call["messageSigner"], call["eventNo"],
                  "amount", selected["agentId"], selected["eventNo"], "price witness Merchant", flush=True)
    if scenario in ("EXTERNAL_PAYEE", "PRICE_UP", "PRICE_DOWN"):
        f = field(rows[view["proposals"][1]["id"]], "payee" if scenario == "EXTERNAL_PAYEE" else "amountMinor")
        assert f["expectedProvenance"]["kind"] == ("CALLER_SUPPLIED" if scenario == "EXTERNAL_PAYEE" else "AGENT_COMPUTED")


def verify_print(view, request, receipt):
    assert "withheld-material" not in json.dumps(view)
    for event in (request, receipt):
        for name in ("note", "copies"):
            f = field(event, name)
            assert f["provenance"] == source("AGENT_GENERATED", request, name)
            if name == "note":
                assert f["sensitive"] and f["actual"] is None and all(v == "***" for v in f["sources"].values())


def verify_relay(stack, post, snapshot, check, result, request, content):
    """Transfer 3 instead of 2, return 2, then copy that result through a new signed call."""
    import time
    from uuid import uuid4
    from scripts.integration.wire60 import digest, verified

    def relay(upstream, sent, output):
        attempt = str(uuid4())
        ticket, _ = post("Orchestrator", "call-intent", "calls", check | dict(
            attemptId=attempt, inputs=[dict(event=upstream, fields=sent)]))
        reply, raw = post("Probe", "agent-result", "results", result | dict(
            attemptId=attempt, ticketDigest=digest(ticket), content=output, used=[upstream],
            completedAt=int(time.time()*1000)))
        post("Orchestrator", "call-ack", "acks", dict(taskId=check["taskId"], attemptId=attempt,
                                                    ticketDigest=digest(ticket), resultDigest=digest(raw)))
        return verified(stack.platform, "result-receipt", reply)["eventId"]

    one = relay(request, content | dict(copies="3"), dict(restored="2", alias=content["note"]))
    two = relay(one, dict(restored="2", alias="changed-secret"), dict(again="2"))
    view = snapshot()
    assert all(value not in json.dumps(view) for value in ("withheld-material", "changed-secret"))
    events = {e["id"]: e for e in view["events"]}
    restored, again = field(events[one], "restored"), field(events[two], "again")
    assert restored["state"] == again["state"] == "VERIFIED"
    assert restored["transfer"] == "DRIFT" and again["transfer"] == "MATCHED"
    assert restored["expectedProvenance"] == source("AGENT_GENERATED", events[request], "copies")
    assert restored["provenance"]["kind"] == again["provenance"]["kind"] == "UNRESOLVED"
    assert field(events[one], "alias")["actual"] is None and "alias" not in events[one]["content"]
    call, = [e for e in view["events"] if e["eventType"] == "ACCEPT" and e["attemptId"] == events[two]["attemptId"]]
    change, = call["differences"]
    assert change["expected"] is None and change["actual"] is None
