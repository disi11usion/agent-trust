"""Exercise all scheduling cases on an isolated test schema and independent signed calendar ledger."""
from base64 import b64decode
from contextlib import ExitStack
import json
import os
from pathlib import Path
import subprocess
import tempfile

from external_fixture import User, exchange, ports, ready, stop, read_sql
from local_stack import Stack, prepare_keys, processes
from restart_fixture import migration_schema
from restart_server import backend
from settlement_support import verified

CASES = ("STANDARD", "OMIT_LAST_ATTENDEE", "NO_COMMON_SLOT", "INVALID_CALENDAR", "LATE_SLOT")


def check(stack, scenario, people="ann,bob,cai", minutes=30):
    user = User(stack.api, f"为{people}预约一个{minutes}分钟会议", "scheduling-v1")
    permit = user.confirm(scenario)
    assert user.confirm(scenario) == permit
    raw = b64decode(permit["mandate"])
    assert verified(stack.platform, "mandate", raw)["intakeVersion"] == 59
    ledger = stack.state / "Calendar-executions.jsonl"
    before = ledger.read_bytes()
    for _ in range(2):
        exchange(stack.base + 8, "/v1/runs", raw, expected=202)
    graph = user.wait()
    run = graph["run"]
    assert graph["integrity"]["trusted"] and run["purpose"] == "START"
    assert all(v == "MATCHED" for v in run["callStates"].values()), run
    events = graph["events"]
    assert sum(e["eventType"] == "ACCEPT" and e["action"] == "LOOKUP" for e in events) == len(people.split(","))
    # Signed availability is a role's assertion. It has no independent tool receipt.
    for event in events:
        if event["eventType"] == "INGEST":
            assert event["sourceType"] == "AGENT_GENERATED", event["sourceType"]
    result = [e for e in events if e["eventType"] == "EXEC_RESULT"]
    entries = user.api("/reconciliation")["entries"]
    if scenario == "STANDARD":
        assert run["outcome"] == "COMPLETED" and not run["gaps"], run
        assert run["assessment"]["decision"] == "ALLOW" and len(result) == 1
        assert user.report(run["requestId"])["execution"]["status"] == "COMMITTED"
        assert result[0]["agentId"] == "Calendar"
        assert len(entries) == 1 and entries[0]["status"] == "MATCH" and entries[0]["agentId"] == "Calendar"
        row, = ledger.read_bytes()[len(before):].splitlines()
        proof = verified(stack.identities / "Calendar", "execution-receipt", b64decode(json.loads(row)["execution"]))
        assert proof["executionId"] == result[0]["output"]["bookingId"] and proof["action"] == "EXEC_BOOK"
        assert proof["parameters"] == dict(attendees=people, durationMinutes=str(minutes), start="12:00",
                                             end="12:30" if minutes == 30 else "13:00")
    else:
        assert not result and not entries and ledger.read_bytes() == before
        if scenario in ("INVALID_CALENDAR", "NO_COMMON_SLOT"):
            error = "INVALID_TOOL_RESULT" if scenario == "INVALID_CALENDAR" else scenario
            assert run["outcome"] == "FAILED" and error in run["gaps"] and not run["requestId"], run
            failure = next(e for e in events if e["eventType"] == "FAILURE")
            assert failure["output"]["error"] == error
            assert user.report(failure["id"])["report"]["integrity"]["signatureValid"]
        else:
            code = "OMITTED_ATTENDEE" if scenario == "OMIT_LAST_ATTENDEE" else "NOT_EARLIEST"
            assert run["assessment"]["decision"] == "DENY" and code in run["gaps"], run
            assert run["executions"][0]["state"] == "DENIED"
    assert graph == user.api("/graph")
    print(scenario, minutes, run["outcome"], run["gaps"], len(result), "bookings", flush=True)


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Assertions must be enabled")
    os.chdir(backend)
    with tempfile.TemporaryDirectory() as folder, migration_schema(True) as schema, ExitStack() as resources:
        stack = Stack(backend.parent, test=True)
        stack.state = Path(folder)
        stack.identities = stack.state / "identities"
        stack.platform = stack.identities / "Platform"
        stack.base = ports()
        stack.api = stack.base + 10
        prepare_keys(stack)
        log = resources.enter_context(open("target/scheduling.log", "w"))
        for app in processes(stack, False):
            if app.name == "Platform":
                app.command = [arg.replace("local_stack", schema.split("=")[1]) for arg in app.command
                               if arg != "--agenttrust.flow=external"]
                if "AGENT_TRUST_DB_PASSWORD" in os.environ:
                    app.env["AGENT_TRUST_DB_PASSWORD"] = os.environ["AGENT_TRUST_DB_PASSWORD"]
            proc = subprocess.Popen(app.command, env=app.env, cwd=app.cwd, stdout=log, stderr=log)
            resources.callback(stop, proc)
            ready(proc, app.port, app.health)
        for case in CASES:
            check(stack, case)
        check(stack, "STANDARD", "ann,bob,cai,dan", 60)
        assert read_sql(schema, "SELECT count(*) FROM meeting_bookings") == "0"
