"""Exercise an actual pre-POLICY-39 JAR against a disposable schema on agent_trust_test."""
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request

from restart_fixture import generate_keys, migration_schema, public_keys
import restart_server as server
from legacy_runtime import request, service


def conflict(path, body):
    try:
        request(path, body)
    except urllib.error.HTTPError as error:
        assert error.code == 409 and json.load(error)["code"] == "RULES_CHANGED"
    else:
        raise AssertionError("Legacy task resumed")


def create(text="比较三家商户，购买最低价的同款机械键盘，预算500元"):
    return "/api/tasks/" + request("/api/tasks", {"originalRequest": text})["task"]["id"]


def revoke(path):
    # The controller returns no JSON. Check both the HTTP response and the signed terminal event.
    req = urllib.request.Request(server.base + path + "/revoke", data=b'{"version":1}',
                                 headers={"Content-Type": "application/json"})
    with server.client.open(req, timeout=8) as response:
        assert response.status in (200, 204) and not response.read()
    assert request(path + "/graph")["events"][-1]["eventType"] == "REVOKE"


if len(sys.argv) != 2 or not Path(sys.argv[1]).is_file():
    raise SystemExit("Usage: python3 scripts/policy-test.py backend/target/pre-policy.jar")
old_jar = Path(sys.argv[1]).resolve()
os.chdir(server.backend)
confirm = {"version": 1, "inputs": "STANDARD"}
bad = {"version": 1, "inputs": "WRONG_CHOICE"}
with migration_schema(True) as query, tempfile.TemporaryDirectory() as keys:
    generate_keys(keys)
    with service(keys, artifact=old_jar, schema_query=query):
        paid, initial, pending, denied = create(), create(), create(), create()
        waiting = create("比较三家商户，同款机械键盘，合理就行")
        order = request(paid + "/confirm", confirm)
        pay = "/api/events/" + order["paymentRequestId"]
        receipt = request(pay + "/execute", {})
        next_id = request(pending + "/confirm", confirm)["paymentRequestId"]
        held = request(waiting + "/confirm", confirm)["eventId"]
        digest = request("/api/events/" + held + "/trace-report")["report"]["requestHash"]
        denial = request(denied + "/confirm", bad)
        before = {p: request(p + "/graph") for p in (paid, initial, pending, waiting, denied)}

    with service(keys, schema_query=query):
        assert request(pay + "/execute", {}) == dict(receipt, replay=True)
        assert request(paid + "/recover", confirm) == dict(order, replay=True)
        review = request(pay + "/trace-report")
        assert review["rules"]["status"] == "UNRECORDED" and review["decisionDetailsStatus"] == "UNSIGNED"
        retry = request(denied + "/confirm", bad)
        assert retry["replay"] and retry["eventId"] == denial["eventId"]
        assert retry["assessment"]["reasonCode"] == denial["assessment"]["reasonCode"]
        assert not retry["assessment"]["findings"]
        conflict(initial + "/confirm", confirm)
        conflict(waiting + "/approve", dict(version=2, eventId=held, requestHash=digest))
        conflict("/api/events/" + next_id + "/execute", {})
        for path, graph in before.items():
            assert request(path + "/graph") == graph
        revoke(pending)
        revoke(waiting)
        print("Replayed signed outcomes, 3 RULES_CHANGED, 5 unchanged graphs, 2 revocations")
        task = create()
        event = request(task + "/confirm", confirm)["eventId"]
        report = "/api/events/" + event + "/trace-report"
        assert request(report)["rules"]["status"] == "MATCH"

    with server.service(keys, schema_query=query) as current:
        conflict(initial + "/confirm", confirm)
        conflict(denied + "/recover", bad)
        conflict("/api/events/" + next_id + "/execute", {})
        for path in (paid, initial, denied):
            assert request(path + "/graph") == before[path]
        assert request(pay + "/trace-report") == review
        print("Current platform: old evidence unchanged, no internal writes")

    # Only change the isolated test ROOT after shutting down its signer.
    schema = query.removeprefix("?currentSchema=")
    assert schema.startswith("legacy_") and schema[7:].isalnum()
    sql = """UPDATE :"schema".execution_events
             SET output_summary=jsonb_set(output_summary,'{rulesVersion}',to_jsonb('edited'::text))
             WHERE task_id=:'task' AND event_type='ROOT';"""
    subprocess.run(["psql", "-X", "-v", "ON_ERROR_STOP=1", "-h", str(Path("../.local").resolve()),
                    "-p", os.getenv("AGENT_TRUST_DB_PORT", "55432"), "-U", "agent_trust", "-d", "agent_trust_test",
                    "-v", "schema=" + schema, "-v", "task=" + task.split("/")[-1]], input=sql, text=True, check=True)
    with service(public_keys(keys), verify_only=True, schema_query=query):
        damaged = request(report)
        assert damaged["rules"]["status"] == "UNVERIFIED"
        assert damaged["report"]["reconstructionStatus"] == "INVALID"
        assert damaged["execution"]["status"] == "UNKNOWN"
        print("Public-key-only restart rejected an edited rules version")
