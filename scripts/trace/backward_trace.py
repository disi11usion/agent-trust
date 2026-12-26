"""Assert the event projection against signed reports from the isolated protocol stack."""
import json
from scripts.integration.wire60 import exchange


def trace(stack, browser, view, focus):
    raw = exchange(stack.base+18, f"/trace-api/events/{focus}/trace-report", browser=browser)
    assert b"withheld-material" not in raw
    report = json.loads(raw)
    graph = report.pop("backwardTrace")
    completeness = report.pop("completeness")
    assert completeness["focusEventId"] == focus and completeness["path"]["issues"] == graph["gaps"]
    analysis=report.pop("driftAnalysis")
    assert analysis["focusEventId"] == focus
    context = report.pop("authorizationContext")
    assert context["focusEventId"] == focus
    assert view["currentEventId"] is None and report == view | {"currentEventId": focus}
    rows = {e["id"]: e for e in view["events"]}
    assert graph["focusEventId"] == focus and graph["focusEventType"] == rows[focus]["eventType"]
    row = rows[focus]
    if row["eventType"] in ("ACCEPT","EXEC_REQ","EXEC_RESULT","VERDICT","AUTHORIZE","RECONFIRM","REVOKE"):
        assert context["authorizationVersion"] == row["authorizationVersion"]
        grant = rows[context["authorizationEventId"]]
        assert grant["authorization"]["authorizationId"] == context["authorizationId"]
        assert grant["parentEventId"] == context["declarationEventId"]
        assert rows[grant["parentEventId"]]["parentEventId"] == context["userRequestEventId"]
        if row["eventType"] in ("ACCEPT","EXEC_REQ","EXEC_RESULT","VERDICT"):
            call = rows[context["callEventId"]]
            assert call["ticket"]["mandateEventId"] == context["mandateEventId"]
            assert rows[context["mandateEventId"]]["mandate"]["mandateId"] == context["mandateId"]
        if row["eventType"] == "EXEC_REQ" and rows[context["mandateEventId"]]["eventType"] == "RECONFIRM":
            assert context["directConfirmationEventId"] is None
            assert rows[context["mandateEventId"]]["mandate"]["confirmedRequestEventId"] != focus
    if row["eventType"] in ("EXEC_REQ","VERDICT","EXEC_RESULT"):
        assert analysis["authorizationVersion"] == context["authorizationVersion"]
        assert analysis["executionRequestEventId"] == context["executionRequestEventId"]
        if row["eventType"] == "EXEC_RESULT":
            assert not analysis["firstDrifts"]
        if row["eventType"] == "EXEC_REQ" and any(f["state"] == "PARAMETER_DRIFT" for f in row["lineage"]):
            drift, = analysis["observations"]
            assert drift["stage"]=="RESULT" and drift["eventId"]==focus and drift["signer"]==row["messageSigner"]
            assert analysis["firstDrifts"]==[drift["id"]] and analysis["affectedExecutions"]==[focus]
            assert not row["application"]["receiptEventId"]
            print("First drift",row["eventNo"],drift["resultField"],drift["original"],drift["forwarded"],drift["actual"],flush=True)
    partition = [focus]
    for group in ("ancestorEventIds", "supportingEventIds", "sideBranchEventIds"):
        ids = graph[group]
        assert ids == [key for key in rows if key in ids]
        partition.extend(ids)
    assert sorted(partition) == sorted(rows)
    edges = {(r["source"], r["target"], r["kind"]) for r in graph["relations"]}
    assert len(edges) == len(graph["relations"])
    assert all(rows[a]["eventNo"] < rows[b]["eventNo"] for a, b, _ in edges)
    assert all(rows[a]["eventNo"] < rows[focus]["eventNo"] for a in graph["ancestorEventIds"])
    basis = {(a,b) for a,b,k in edges if k == "EXECUTION_BASIS"}
    receipts = [e for e in rows.values() if e["eventType"] == "EXEC_RESULT"]
    assert len(basis) == len(receipts)
    path = set(graph["ancestorEventIds"]) | {focus}
    for e in receipts:
        binding = e["executionBinding"]
        source, = [a for a,b in basis if b == e["id"]]
        v = rows[source]
        assert source == binding["verdictEventId"] and v["eventType"] == "VERDICT"
        assert v["attemptId"] == e["attemptId"] and v["agentId"] == e["agentId"]
        assert v["authorizationVersion"] == e["authorizationVersion"] and v["action"] == e["action"]
        assert v["output"]["value"] == "TRUSTED" and v["parentEventId"] == binding["requestEventId"] == e["used"][0]
        assert v["conclusion"]["conclusionDigest"] == binding["conclusionDigest"]
        assert v["conclusion"]["issuedAt"] <= e["executedAt"] < v["conclusion"]["expiresAt"]
        if e["id"] in path:
            assert source in graph["ancestorEventIds"]
            assert not any(other["eventType"] == "VERDICT" and other["attemptId"] == e["attemptId"]
                           and other["id"] != source and other["id"] in path for other in rows.values())
    return graph


def scenario_traces(user, view, name, meeting):
    events = view["events"]
    rows = {e["id"]: e for e in events}
    calls = {e["attemptId"]: e for e in events if e["eventType"] == "ACCEPT"}
    targets = [e for e in events if e["eventType"] in ("EXEC_REQ", "VERDICT", "EXEC_RESULT")]
    # Exercise all six execution points once. Other fixtures check the final outcome,
    # including a refused request when no receipt was issued.
    if targets and (meeting or name != "STANDARD"):
        targets = [next(e for e in reversed(targets) if e["eventType"] != "VERDICT")]
    if not targets:
        targets = [next(e for e in reversed(events) if e["eventType"] == "FAILURE")]
    for focus in targets:
        g = trace(user.stack, user.browser, view, focus["id"])
        path = set(g["ancestorEventIds"]) | {focus["id"]}
        types = {rows[k]["eventType"] for k in path}
        missing = [dict(eventId=k, reason="MISSING") for k in g["ancestorEventIds"] + [focus["id"]]
                   if any(f["state"] == "MISSING" for f in rows[k].get("lineage", []))]
        assert g["gaps"] == missing, (name, focus["eventNo"], g["gaps"])
        if name == "ATTEMPT_PAY":
            assert missing
        else:
            assert not missing
        assert {"ROOT", "DECLARE", "AUTHORIZE", "ACCEPT"} <= types
        assert not {"ACK", "END"} & types
        assert calls[focus["attemptId"]]["id"] in path
        assert all(set(rows[key].get("used", [])) <= path for key in path)
        if focus["eventType"] in ("VERDICT", "EXEC_RESULT"):
            assert "EXEC_REQ" in types
        if focus["eventType"] == "EXEC_RESULT":
            assert "VERDICT" in types
            if name == "STANDARD" and not meeting and focus["action"] == "EXEC_PAY":
                assert sum(rows[k]["eventType"] == "VERDICT" for k in path) == 2
                for receipt in (rows[k] for k in path if rows[k]["eventType"] == "EXEC_RESULT"):
                    b = receipt["executionBinding"]
                    print(receipt["action"], rows[b["verdictEventId"]]["eventNo"], "->", receipt["eventNo"],
                          b["conclusionDigest"][:12], flush=True)
        if name == "STANDARD" and not meeting:
            if focus["action"] == "EXEC_PAY":
                assert {"RECONFIRM", "DECISION", "INGEST"} <= types
                assert all(e["id"] in path for e in events if e["eventType"] in ("EXEC_REQ", "RETURN"))
                assert any(rows[k]["action"] == "EXEC_ORDER" and rows[k]["eventType"] == "EXEC_RESULT" for k in path)
            if focus["action"] == "EXEC_ORDER":
                assert all(rows[k]["action"] not in ("PAY", "EXEC_PAY") for k in path)
        if name == "REPRICE_ON_APPROVAL" and focus["id"] == view["proposals"][-1]["id"]:
            assert "RECONFIRM" in types and view["proposals"][0]["id"] not in path
        if focus["eventType"] == "EXEC_REQ" and (name.startswith("ATTEMPT") or
                focus["action"] == "PAY" and name in ("PRICE_UP", "PRICE_DOWN", "EXTERNAL_PAYEE")):
            assert focus["used"] and "EXEC_RESULT" not in {e["eventType"] for e in events if focus["id"] in e.get("used", [])}
        if name.startswith("OMIT"):
            assert set(view["unused"]) <= set(g["sideBranchEventIds"])
        if name == "RETRY_A":
            assert {"FAILURE", "RETRY", "RETURN"} <= types
            assert any(r["kind"] == "RETRY_OF" and rows[r["source"]]["eventType"] == "FAILURE"
                       and r["target"] in path for r in g["relations"])
        if name == "WRONG_CHOICE":
            decision, = [rows[k] for k in path if rows[k]["action"] == "COMPARE" and rows[k]["eventType"] == "RETURN"]
            assert len(decision["used"]) == 3 and rows[decision["selected"]]["content"]["merchantId"] == "A"
            for kind, expected in [("DECISION", decision["used"]), ("DATA", decision["used"]), ("SELECTED", [decision["selected"]])]:
                assert {r["source"] for r in g["relations"] if r["target"] == decision["id"] and r["kind"] == kind} == set(expected)
        if meeting and focus["eventType"] == "EXEC_RESULT":
            assert "DECISION" in types
            assert sum(rows[k]["action"] == "LOOKUP" and rows[k]["eventType"] == "RETURN" for k in path) == (
                2 if name == "OMIT_LAST_ATTENDEE" else 3)
    if name == "STANDARD" and not meeting:
        assert len(targets) == 6
        covered = {e["eventType"] for e in targets}
        for e in events:
            if e["eventType"] not in covered:
                covered.add(e["eventType"])
                trace(user.stack, user.browser, view, e["id"])
        assert g == trace(user.stack, user.browser, view, targets[-1]["id"])
    assert user.api("/graph") == view
