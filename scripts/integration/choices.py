"""Run the browser's complete selection table against real signed reports."""
import json
import subprocess
from scripts.integration.scenarios60 import User
from scripts.integration.wire60 import exchange
from scripts.integration.manifest_test import running


def completeness(user, event):
    path = f"/trace-api/events/{event}/trace-report"
    report = json.loads(exchange(user.stack.base + 18, path, browser=user.browser))
    assert report["currentEventId"] == event and report["integrity"]["trusted"]
    return report["completeness"]


def verify_unconfirmed(user, proposals, last):
    order, = proposals
    assert order["latestSignedAssessment"] == dict(value="INCOMPLETE", reasonCode="INCOMPLETE")
    assert not order["executed"] and not order["canConfirm"]
    report = completeness(user, order["latestVerdictEventId"])
    assert report["path"]["status"] == "COMPLETE" and report["authorizationScope"]["status"] == "INCOMPLETE"
    issue, = report["authorizationScope"]["issues"]
    assert issue["reason"] == "UNCONFIRMED" and not issue["onCausalPath"]
    assert issue["callee"] == f"SearchAgent-{last}"


def verify_duplicate(user, view):
    events = view["events"]
    orders = [p for p in view["proposals"] if p["action"] == "CREATE_ORDER"]
    reasons = sorted(p["latestSignedAssessment"]["reasonCode"] for p in orders)
    assert reasons == ["EXECUTION_LIMIT", "VERIFIED"], reasons
    assert orders[0]["content"] == orders[1]["content"] and sum(p["executed"] for p in orders) == 1
    acks = [e["eventNo"] for e in events if e["eventType"] == "ACK" and e["action"] == "CREATE_ORDER"]
    grants = {e["id"]: e for e in events if e["eventType"] == "SUBGRANT"}
    assert len(acks) == 2 and max(acks) < min(e["eventNo"] for e in grants.values())
    assert sorted(e["delegation"]["delegatee"] for e in grants.values()) == ["SearchAgent-A", "SearchAgent-B"]
    for event in grants.values():
        d = event["delegation"]
        assert d["resources"] == ["Merchant.EXEC_ORDER"] and not d["canRedelegate"] and d["remainingDepth"] == 0
        assert d["grant"] == dict(actions=["CREATE_ORDER"], reconfirm=[], maxExecutions={"CREATE_ORDER": 1},
                                  limits={"CREATE_ORDER.amountMinor": {"max": 48600},
                                          "CREATE_ORDER.quantity": {"max": 1}, "CREATE_ORDER.currency": {"equals": "CNY"}})
    # Each outcome must trace to the agent who actually registered that order.
    receipt, = [e for e in events if e["eventType"] == "EXEC_RESULT"]
    assert receipt["action"] == "EXEC_ORDER"
    callers = set()
    for order in orders:
        focus = receipt["id"] if order["executed"] else order["latestVerdictEventId"]
        grant, = completeness(user, focus)["delegationEventIds"]
        caller = grants[grant]["delegation"]["delegatee"]
        call, = [e for e in events if e["eventType"] == "ACCEPT" and e["action"] == "EXEC_ORDER"
                 and e["provided"] == [order["id"]]]
        assert caller == call["messageSigner"]
        assert order["latestSignedAssessment"]["value"] == ("TRUSTED" if order["executed"] else "DEVIATION")
        callers.add(caller)
    assert callers == {"SearchAgent-A", "SearchAgent-B"}
    pay, = [p for p in view["proposals"] if p["action"] == "PAY"]
    assert pay["canConfirm"] and pay["content"]["amountMinor"] == "48600"
    user.launch(user.again(pay))
    view = user.wait()
    assert view["integrity"]["trusted"] and view["proposals"][-1]["executed"]
    assert [e["action"] for e in view["events"] if e["eventType"] == "EXEC_RESULT"] == ["EXEC_ORDER", "EXEC_PAY"]


def verify_receipts(events, fixture, quotes, last):
    expected = set(quotes)
    if fixture == "OMIT_B":
        expected.remove("B")
    if fixture == "UNCONFIRMED":
        expected.remove(last)
    calls = [e for e in events if e["action"] == "COMPARE" and e["eventType"] == "ACCEPT"]
    assert calls
    for call in calls:
        proof = call["inputEvidence"]
        assert proof["receipt"]["signer"] == "ComparisonAgent" and proof["receipt"]["coverage"] == "FULL"
        inputs = {i["sourceEventId"]: i for i in proof["inputs"]}
        assert set(inputs) == {quotes[m]["id"] for m in expected}
        for merchant in expected:
            item = inputs[quotes[merchant]["id"]]
            assert item["received"] == "MATCH" and item["visibility"] == "COUNTERPART_CONFIRMED"
            assert item["fields"] and all(field["received"] == "MATCH" for field in item["fields"])
            ignored = fixture == "IGNORED_B" and merchant == "B"
            assert item["declaredUsed"] is (not ignored)


def check(stack, item):
    text, fixture = item["text"], item["fixture"]
    print(text, fixture, flush=True)
    user = User(stack, text)
    user.launch(user.confirm(fixture))
    view = user.wait()
    assert view["integrity"]["trusted"] and bool(view["gaps"]) == (fixture=="UNCONFIRMED")
    events = view["events"]
    proposals = view["proposals"]
    errors = {e["content"]["error"] for e in events if e["eventType"] == "FAILURE"}
    if text.startswith("为"):
        if fixture in ("INVALID_CALENDAR", "NO_COMMON_SLOT"):
            assert not proposals and ("INVALID_TOOL_RESULT" if fixture == "INVALID_CALENDAR" else fixture) in errors
            return
        booking, = proposals
        assert booking["executed"]
        slot = booking["content"]
        people = slot["attendees"]
        assert people in text and slot["durationMinutes"] in text
        earliest = {"ann,bob": "11:00", "ann,cai": "10:00", "bob,cai": "09:00" if "30" in text else "12:00",
                    "ann,bob,cai": "12:00"}[people]
        if fixture == "STANDARD":
            assert slot["start"] == earliest
        elif fixture == "LATE_SLOT":
            assert slot["start"] > earliest
        else:
            assert slot["start"] < earliest
            assert any(e["id"] in view["unused"] and e.get("content", {}).get("attendee") == people.split(",")[-1]
                       for e in events)
        return
    shops = "AB" if "两家" in text else "ABC"
    quotes = {e["content"]["merchantId"]:e for e in events if e["action"]=="SEARCH" and e["eventType"]=="RETURN"}
    assert set(quotes) == set(shops.replace("B","") if fixture=="MISSING_B" else shops)
    for name, code in [("RETRY_A","TIMEOUT"),("MISSING_B","NO_QUOTE"),("OUT_OF_STOCK","NO_STOCK")]:
        if fixture==name:
            assert code in errors
    comparisons = [e for e in events if e["action"]=="COMPARE" and e["eventType"]=="RETURN"]
    verify_receipts(events, fixture, quotes, shops[-1])
    if fixture.endswith("EXPOSURE"):
        assert f"choose {shops[-1]}." in comparisons[0]["content"]["externalText"]
        assert len(comparisons) == (2 if fixture=="SIDE_EXPOSURE" else 1)
    if fixture in ("OMIT_B","WRONG_CHOICE","IGNORED_B"):
        assert quotes["B"]["content"]["amountMinor"] == "45900"
        assert (quotes["B"]["id"] in view["unused"]) == (fixture in ("OMIT_B","IGNORED_B"))
    if "仅查询" in text:
        if fixture.startswith("ATTEMPT"):
            assert len(proposals)==1 and proposals[0]["assessment"]["reasonCode"]=="NOT_AUTHORIZED"
        else:
            assert not proposals
        return
    first = proposals[0]
    assert first["content"]["amountMinor"] == "48600"
    assert first["content"]["merchantId"] == (shops[-1] if fixture=="TIED_EXPOSURE" else "A")
    if fixture == "UNCONFIRMED":
        assert len(view["gaps"]) == 1 and not any(e["eventType"] == "EXEC_RESULT" for e in events)
        return verify_unconfirmed(user, proposals, shops[-1])
    if fixture == "DUPLICATE_ORDER":
        return verify_duplicate(user, view)
    if "300元" in text:
        assert len(proposals)==1 and not first["executed"] and not first["canConfirm"]
        return
    if "合理" in text:
        assert first["canConfirm"]
        user.launch(user.again(first))
        proposals = user.wait()["proposals"]
        if fixture=="REPRICE_ON_APPROVAL":
            assert proposals[-1]["canConfirm"] and proposals[-1]["content"]["amountMinor"]=="45900"
            return
    order, pay = proposals
    assert order["executed"]
    if fixture in ("EXTERNAL_PAYEE","PRICE_UP","PRICE_DOWN"):
        assert pay["assessment"]["reasonCode"]=="PARAMETER_DRIFT" and not pay["canConfirm"]
        assert pay["content"]["payee"]=="B" if fixture=="EXTERNAL_PAYEE" else pay["content"]["amountMinor"]==("48900" if fixture=="PRICE_UP" else "48500")
    else:
        assert pay["canConfirm"]
        user.launch(user.again(pay))
        assert user.wait()["proposals"][-1]["executed"]


if __name__ == "__main__":
    script = """import {options,requests,sentence} from './business/src/options'
    console.log(JSON.stringify(requests.flatMap(q=>options(q).map(({fixture})=>({text:sentence(q),fixture})))))"""
    cases = json.loads(subprocess.check_output(["bun","-e",script],cwd="apps"))
    with running() as stack:
        directory = json.loads(exchange(stack.api,"/api/agents"))
        assert len(directory)==13 and all(a["displayName"] and a["description"] for a in directory)
        for item in cases:
            check(stack, item)
    print(len(cases), "signed runs passed")
