"""Check authorization references independently against the signed events in the same snapshot."""
import json
from scripts.integration.wire60 import digest
from scripts.integration.wire60 import exchange


def context(user, view, event):
    raw = exchange(user.stack.base+18, "/trace-api/events/" + event["id"] + "/trace-report", browser=user.browser)
    report = json.loads(raw)
    assert report["integrity"] == view["integrity"]
    assert report["authorizationHistory"] == view["authorizationHistory"]
    c = report["authorizationContext"]
    assert c["focusEventId"] == event["id"]
    return c


def preserved_state(user):
    task = user.id
    s = user.stack
    # Read-only comparisons of actual persisted data, separate from time-dependent UI observations.
    original = s.sql(f"""select count(*), string_agg(signature,',' order by event_no),
                         string_agg(history_hash,',' order by event_no)
                         from execution_events where task_id='{task}'""")
    grants = s.sql(f"select row_to_json(a) from authorizations a where task_id='{task}' order by version")
    return original, grants, digest((s.state / "Merchant-executions.jsonl").read_bytes())


def history(user, view):
    rows = {e["id"]: e for e in view["events"]}
    grants = view["authorizationHistory"]
    assert [d["declarationVersion"] for d in grants] == [1, 3, 4]
    assert [d["authorizationVersion"] for d in grants] == [1, 2, 3]
    assert all(g["userAction"]["evidence"] == "CLIENT_SIGNED" for g in grants)
    assert grants[0]["revocationAction"]["evidence"] == "SUPERSEDED"
    assert grants[0]["revocationAction"]["messageDigest"] == grants[1]["userAction"]["messageDigest"]
    assert grants[1]["revocationAction"]["evidence"] == "CLIENT_SIGNED"
    assert len({g["authorizationId"] for g in grants}) == 3
    assert [d["authorizationEventId"] for d in view["declarations"]] == [
        grants[0]["authorizationEventId"], None, grants[1]["authorizationEventId"], grants[2]["authorizationEventId"]]
    for i, g in enumerate(grants):
        grant = rows[g["authorizationEventId"]]
        declaration = rows[grant["parentEventId"]]
        request = rows[declaration["parentEventId"]]
        assert g["declarationEventId"] == declaration["id"] and request["id"] == g["userRequestEventId"]
        assert g["declarationDigest"] == declaration["declarationDigest"] == grant["authorization"]["declarationDigest"]
        assert g["authorizationId"] == grant["authorization"]["authorizationId"]
        assert g["catalogDigest"] == grant["authorization"]["catalogDigest"]
        assert g["authorizedAt"] == grant["at"] and g["expiresAt"] == grant["authorization"]["expiresAt"]
        assert g["plan"] == view["declarations"][g["declarationVersion"]-1]["declaration"]["plan"]
        assert g["successorEventId"] == (grants[i+1]["authorizationEventId"] if i<2 else None)
        assert g["revocationEventId"] and g["revokedAt"] == rows[g["revocationEventId"]]["at"]
        assert len(g["proposalEventIds"]) == 2 and len(g["receiptEventIds"]) == (2 if i<2 else 1)
        assert not g["gaps"]
        for key in g["mandateEventIds"]:
            run = rows[key]
            c = context(user, view, run)
            assert c["mandateId"] == run["mandate"]["mandateId"]
            if run["eventType"] == "RECONFIRM":
                target = rows[run["mandate"]["confirmedRequestEventId"]]
                assert target["eventHash"] == run["mandate"]["requestHash"]
                assert run["id"] in target["application"]["confirmationEventIds"]
                assert c["directConfirmationEventId"] == run["id"]
        for key in [grant["id"],g["revocationEventId"],*g["proposalEventIds"],*g["receiptEventIds"]]:
            c = context(user,view,rows[key])
            assert all(c[k] == g[k] for k in ("authorizationId","authorizationVersion","authorizationEventId",
                                              "declarationEventId","declarationVersion","userRequestEventId"))
            if rows[key]["eventType"] == "EXEC_RESULT":
                binding=rows[key]["executionBinding"]
                assert c["verdictEventId"] == binding["verdictEventId"] and c["executionRequestEventId"] == binding["requestEventId"]
                call=rows[c["callEventId"]]
                assert call["attemptId"] == rows[key]["attemptId"] and c["mandateId"] == call["ticket"]["mandateId"]
                assert rows[c["mandateEventId"]]["eventType"] == ("RECONFIRM" if rows[key]["action"]=="EXEC_PAY" else "AUTHORIZE")
                assert bool(c["directConfirmationEventId"]) == (rows[key]["action"]=="EXEC_PAY")
                assert context(user,view,rows[c["verdictEventId"]])["receiptEventId"]==key
                assert context(user,view,call)["mandateEventId"] == c["mandateEventId"]
        print("Grant",i+1,"request",request["eventNo"],"declaration",g["declarationVersion"],"authorize",grant["eventNo"],
              "receipts",[(rows[k]["eventNo"], rows[rows[k]["executionBinding"]["verdictEventId"]]["eventNo"]) for k in g["receiptEventIds"]],
              "revocation",rows[g["revocationEventId"]]["eventNo"],flush=True)
    pending=rows[grants[-1]["proposalEventIds"][-1]]["application"]
    assert not pending["verdictEventIds"] and pending["receiptEventId"] is None


def renewed_confirmation(user):
    """Let the first permit actually expire. Only the second is delivered to the runner."""
    import time
    user.launch(user.confirm())
    proposal = user.wait()["proposals"][1]
    user.again(proposal)
    before = user.api()
    first = before["events"][-1]
    assert first["eventType"] == "RECONFIRM"
    assert context(user, before, first)["receiptEventId"] is None
    time.sleep(max(0, first["mandate"]["expiresAt"] / 1000 - time.time() + .1))
    user.launch(user.again(proposal))
    view = user.wait()
    a, b = [e for e in view["events"] if e["eventType"] == "RECONFIRM"]
    app = next(e["application"] for e in view["events"] if e["id"] == proposal["id"])
    assert app["confirmationEventIds"] == [a["id"], b["id"]]
    assert app["receiptEventId"] and app["basisEventId"]
    old = context(user, view, a)
    assert old["receiptEventId"] is None and old["verdictEventId"] is None and old["callEventId"] is None
    new = context(user, view, b)
    assert new["receiptEventId"] == app["receiptEventId"] and new["verdictEventId"] == app["basisEventId"]
    receipt = next(e for e in view["events"] if e["id"] == app["receiptEventId"])
    back = context(user, view, receipt)
    assert back["directConfirmationEventId"] == b["id"] and new["callEventId"] == back["callEventId"]
    print("Two confirmations: only the second permit was used", a["eventNo"], b["eventNo"], receipt["eventNo"])
