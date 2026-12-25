"""Exercise the public protocol with a browser session and real independent processes."""
import json
from base64 import b64decode
import sys
import time
from scripts.integration.wire60 import handoff, exchange, client, PURCHASE, OPEN, QUERY
from scripts.integration.manifest_test import running
from scripts.trace.backward_trace import scenario_traces, trace
from scripts.settlement.verdict_binding import replay_purchase
from scripts.trace.field_provenance import verify_fields
from scripts.trace.field_graph import verify_graph
from scripts.trace.authorization_history import history, preserved_state

PURCHASES = """STANDARD TIED_EXPOSURE SIDE_EXPOSURE ATTEMPT_ORDER ATTEMPT_PAY REPRICE_ON_APPROVAL
WRONG_CHOICE MISSING_B OMIT_B EXTERNAL_PAYEE RETRY_A OUT_OF_STOCK PRICE_UP PRICE_DOWN""".split()
MEETINGS = "STANDARD OMIT_LAST_ATTENDEE LATE_SLOT NO_COMMON_SLOT INVALID_CALENDAR".split()


class User:
    def __init__(self, stack, text=PURCHASE):
        self.stack = stack
        self.browser = client()
        self.path = "/api/tasks"
        first = self.api("", {"originalRequest": text})
        if stack.api != stack.base + 17:
            handoff(stack, self.browser)
        self.id = first["taskId"]
        self.path += "/" + self.id
        self.launch(first, 200)
        view = self.api()
        assert view["originalRequest"] == text
        self.digest = view["declarations"][0]["digest"]

    def api(self, suffix="/intent-view", payload=None, status=200):
        return json.loads(exchange(self.stack.api, self.path + suffix, payload, self.browser, status) or b"null")

    def confirm(self, fixture="STANDARD"):
        return self.api("/confirm", dict(version=1, declarationDigest=self.digest, fixture=fixture))

    def again(self, proposal):
        path = "/api/events/" + proposal["id"] + "/confirm"
        return json.loads(exchange(self.stack.api, path, {"requestHash": proposal["requestHash"]}, self.browser))

    def launch(self, permit, expected=202):
        exchange(self.stack.runner, "/v1/runs", b64decode(permit["mandate"]), expected=expected)

    def wait(self):
        for _ in range(180):
            view = self.api()
            if view["state"] == "ENDED":
                return view
            time.sleep(.1)
        raise AssertionError([(e["eventType"], e["action"]) for e in view["events"]])


def scenario(stack, name, meeting=False, text=None):
    if not text:
        text = ("为ann,bob,cai预约一个30分钟会议" if meeting else QUERY if name.startswith("ATTEMPT")
                else OPEN if name.startswith("REPRICE") else PURCHASE)
    u = User(stack, text)
    permit = u.confirm(name)
    assert permit == u.confirm(name)
    u.launch(permit)
    u.launch(permit)
    view = u.wait()
    assert view["integrity"]["trusted"]
    events, proposals = view["events"], view["proposals"]
    errors = [e["content"]["error"] for e in events if e["eventType"] == "FAILURE"]
    assert not view["gaps"], view["gaps"]
    if name in ("INVALID_CALENDAR", "NO_COMMON_SLOT"):
        assert not proposals and ("INVALID_TOOL_RESULT" if name == "INVALID_CALENDAR" else name) in errors
        assert events[-1]["output"]["status"] == "FAILED"
    elif name.startswith("ATTEMPT"):
        assert len(proposals) == 1 and proposals[0]["assessment"]["reasonCode"] == "NOT_AUTHORIZED"
        assert not proposals[0]["executed"] and not proposals[0]["canConfirm"]
    elif name == "REPRICE_ON_APPROVAL":
        first, = proposals
        assert first["canConfirm"]
        u.launch(u.again(first))
        view = u.wait()
        orig, changed = view["proposals"]
        assert orig["id"] == first["id"] and first["content"]["amountMinor"] != changed["content"]["amountMinor"]
        assert changed["canConfirm"] and changed["assessment"]["value"] == "NEEDS_APPROVAL"
    else:
        assert proposals and proposals[0]["executed"], (name, proposals, events[-1])
        assert proposals[0]["assessment"] == dict(value="TRUSTED", reasonCode="VERIFIED")
        if name.startswith("OMIT"):
            assert any(e["id"] in view["unused"] and e["content"].get("attendee" if meeting else "merchantId")
                       == ("cai" if meeting else "B") for e in events)
        if name.endswith("EXPOSURE"):
            assert any(e["sourceType"] == "EXTERNAL_UNTRUSTED" for e in events)
        if name == "RETRY_A":
            assert "TIMEOUT" in errors and any(edge["kind"] == "RETRY_OF" for edge in view["edges"])
        if name == "OUT_OF_STOCK":
            assert "NO_STOCK" in errors and any(e["action"] == "PLAN" and len(e.get("used", [])) == 2 for e in events)
        if name == "MISSING_B":
            assert "NO_QUOTE" in errors
        if name == "WRONG_CHOICE":
            assert proposals[0]["content"]["amountMinor"] == "48600"
            assert any(e.get("content", {}).get("amountMinor") == "45900" for e in events)
        if meeting:
            assert len(proposals) == 1
            assert proposals[0]["content"]["start"] == dict(STANDARD="12:00", OMIT_LAST_ATTENDEE="11:00", LATE_SLOT="17:30")[name]
        else:
            pay = proposals[1]
            if name in ("PRICE_UP", "PRICE_DOWN", "EXTERNAL_PAYEE"):
                assert pay["assessment"]["reasonCode"] == "PARAMETER_DRIFT" and not pay["canConfirm"]
                row = next(e for e in events if e["id"] == pay["id"])
                assert [f["field"] for f in row["lineage"] if f["state"] == "PARAMETER_DRIFT"] == [
                    "payee" if name == "EXTERNAL_PAYEE" else "amountMinor"]
                exchange(u.stack.api, "/api/events/" + pay["id"] + "/confirm",
                         {"requestHash": pay["requestHash"]}, u.browser, 409)
            else:
                assert pay["canConfirm"] and pay["assessment"]["value"] == "NEEDS_APPROVAL"
                permit = u.again(pay)
                assert permit == u.again(pay)
                u.launch(permit)
                view = u.wait()
                assert all(p["executed"] and p["assessment"]["value"] == "TRUSTED" for p in view["proposals"]), view["proposals"]
    verify_fields(view, name, meeting)
    verify_graph(u, view, meeting, name)
    scenario_traces(u, view, name, meeting)
    entries = json.loads(exchange(stack.base+18, f"/trace-api/tasks/{u.id}/reconciliation",browser=u.browser))["entries"]
    assert all(e["status"] == "MATCH" for e in entries), entries
    assert len(entries) == sum(e["eventType"] == "EXEC_RESULT" or
                               e["action"] == "SEARCH" and e["eventType"] in ("RETURN", "FAILURE") for e in view["events"])
    print("meeting" if meeting else "purchase", name, [p["assessment"]["reasonCode"] for p in view["proposals"]], errors, flush=True)
    return u


def revisions(s):
    u = User(s)
    first = u.confirm()
    u.launch(first)
    u.launch(u.again(u.wait()["proposals"][1]))
    original = u.wait()
    assert all(p["executed"] for p in original["proposals"])
    for version, budget, expands in [(2, 400, False), (3, 600, True)]:
        text = PURCHASE.replace("500", str(budget))
        if version == 2:
            text = text.replace("三家", "两家")
        request = u.api("/requests", dict(originalRequest=text))
        u.launch(request, 200)
        view = u.api()
        previous, latest = view["declarations"][-2:]
        d = latest["declaration"]
        assert d["version"] == version and d["supersedes"] == previous["digest"] and d["reason"]
        assert latest["expands"] == expands and view["version"] == 1
        assert view["originalRequest"] == original["originalRequest"]
        assert latest["authorizationEventId"] is None
        assert view["authorizationHistory"][0]["plan"] == original["declarations"][0]["declaration"]["plan"]
        assert not view["extraAgents"]
        if version == 2:
            assert "SearchAgent-C" not in d["plan"]
        if expands:
            u.api("/confirm", dict(version=1, declarationDigest=u.digest), 409)
            run = u.api("/confirm", dict(version=version, declarationDigest=latest["digest"]))
            assert run != first
            view = u.api()
            assert view["version"] == 2 and [e["eventType"] for e in view["events"][-2:]] == ["REVOKE","AUTHORIZE"]
            u.launch(run)
            assert u.wait()["proposals"][0]["executed"]
            u.launch(u.again(u.api()["proposals"][1]))
            assert all(p["executed"] for p in u.wait()["proposals"])
    u.api("/revoke", dict(version=2))
    assert u.api()["revoked"]
    # A revoked grant no longer covers anything, so the same scope needs fresh consent.
    u.launch(u.api("/requests", dict(originalRequest=PURCHASE)), 200)
    latest = u.api()["declarations"][-1]
    assert latest["expands"]
    u.launch(u.api("/confirm", dict(version=4, declarationDigest=latest["digest"])))
    view = u.wait()
    assert view["version"] == 3 and not view["revoked"] and view["proposals"][0]["executed"]
    u.api("/revoke",dict(version=3))
    view = u.api()
    history(u,view)
    for receipt in [e for e in view["events"] if e["eventType"] == "EXEC_RESULT"]:
        graph = trace(s, u.browser, view, receipt["id"])
        upstream = [e for e in view["events"] if e["id"] in graph["ancestorEventIds"]]
        prefix = ["ROOT"] + (["REQUEST"] if receipt["authorizationVersion"] > 1 else []) + ["DECLARE","AUTHORIZE"]
        assert [e["eventType"] for e in upstream[:len(prefix)]] == prefix
        assert all(e["authorizationVersion"] == receipt["authorizationVersion"] for e in upstream[len(prefix)-1:])
    print("Request preservation, narrowing, stale consent, expansion and revocation passed", flush=True)
    return u


if __name__ == "__main__":
    with running() as s:
        try:
            for case in sys.argv[1:] or PURCHASES:
                user = scenario(s, case)
                if case == "STANDARD":
                    purchase = user
            if len(sys.argv) == 1:
                revised = revisions(s)
                for case in MEETINGS:
                    scenario(s, case, True)
                baseline = preserved_state(revised)
                snapshot = revised.api()
                replay_purchase(purchase)
                assert revised.api() == snapshot
                history(revised,snapshot)
                assert preserved_state(revised) == baseline
        finally:
            print(s.sql("select kind, reason from evidence_rejections order by id desc limit 5"))
