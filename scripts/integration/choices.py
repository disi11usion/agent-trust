"""Run the browser's complete selection table against real signed reports."""
import json
import subprocess
from scripts.integration.scenarios60 import User
from scripts.integration.wire60 import exchange
from scripts.integration.manifest_test import running


def check(stack, item):
    text, fixture = item["text"], item["fixture"]
    print(text, fixture, flush=True)
    user = User(stack, text)
    user.launch(user.confirm(fixture))
    view = user.wait()
    assert view["integrity"]["trusted"] and not view["gaps"]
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
    if fixture.endswith("EXPOSURE"):
        assert f"choose {shops[-1]}." in comparisons[0]["content"]["externalText"]
        assert len(comparisons) == (2 if fixture=="SIDE_EXPOSURE" else 1)
    if fixture in ("OMIT_B","WRONG_CHOICE"):
        assert quotes["B"]["content"]["amountMinor"] == "45900"
        assert (quotes["B"]["id"] in view["unused"]) == (fixture=="OMIT_B")
    if "仅查询" in text:
        if fixture.startswith("ATTEMPT"):
            assert len(proposals)==1 and proposals[0]["assessment"]["reasonCode"]=="NOT_AUTHORIZED"
        else:
            assert not proposals
        return
    first = proposals[0]
    assert first["content"]["amountMinor"] == "48600"
    assert first["content"]["merchantId"] == (shops[-1] if fixture=="TIED_EXPOSURE" else "A")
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
