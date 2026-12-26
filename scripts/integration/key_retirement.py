"""Exercise rotation with signed results, witnesses, grants and a separate read-only JVM."""
from pathlib import Path
import json
import sys
import time

from scripts.integration.manifest_test import running
from scripts.integration.scenarios60 import User
from scripts.integration.wire60 import digest, exchange, sign, stop
from scripts.local.local_stack import generate, pin
from scripts.settlement.verdict_binding import restart_read_only


def retire(s, name, cutoff):
    directory = s.identities / "agents" / name
    old, = (directory / "keys").iterdir()
    target = directory / "retired" / str(cutoff)
    target.mkdir(parents=True)
    old.rename(target / old.name)
    return target


def purchase(s):
    u = User(s)
    u.launch(u.confirm())
    assert u.wait()["proposals"][0]["executed"]
    return u


def rotate(s):
    old = purchase(s)
    before = old.api()
    role = "SearchAgent-A"
    stop(s.peers[role])
    former = s.state / "old"
    (s.identities / role).rename(former)
    generate(s.identities / role)
    public = (s.identities / role / "platform.pub").read_bytes()
    pin(s.identities, role, public).write_bytes(public)
    cutoff = int(time.time() * 1000) + 2
    time.sleep(.01)
    retire(s, role, cutoff)
    ((s.identities / "agents" / role / "keys") / (digest(public) + ".pub")).write_bytes(public)
    s.restart("Platform")
    assert old.api() == before
    for route, kind in [("manifests", "agent-manifest"), ("calls", "call-intent"),
                        ("results", "agent-result"), ("acks", "call-ack"), ("runs/end", "run-end"),
                        ("conclusions", "conclusion-request"), ("executions", "execution-receipt"),
                        ("declarations", "task-declaration")]:
        raw = sign(former, dict(issuedAt=1, executedAt=1), kind)
        exchange(s.evidence, "/v1/evidence/" + route, raw, expected=403)
    s.restart(role)
    s.restart("Orchestrator")
    for _ in range(100):
        if len(json.loads(exchange(s.api, "/api/agents"))) == 13:
            break
        time.sleep(.1)
    else:
        raise AssertionError("No renewed manifest")
    new = purchase(s)
    after = new.api()
    assert s.sql(f"select count(frozen_manifest) from task_contracts where task_id='{new.id}'") == "13"
    query = (s.root / "backend/src/main/resources/sql/authorization/contracts.sql").read_text()
    print(s.sql("EXPLAIN (ANALYZE, BUFFERS) " + query.replace(":tasks", f"'{new.id}'")))
    assert old.api() == before
    # A receipt is historical only at the time its containing event was recorded.
    at = int(s.sql(f"select (extract(epoch from occurred_at)*1000)::bigint from execution_events "
                   f"where task_id='{old.id}' and event_type='EXEC_RESULT' order by event_no limit 1"))
    stop(s.peers["Merchant"])
    target = retire(s, "Merchant", at)
    s.restart("Platform")
    failure = old.api(status=422)
    assert failure["eventId"] == next(e["id"] for e in before["events"] if e["eventType"] == "EXEC_RESULT")
    target.rename(target.parent / str(int(time.time()*1000)))
    restart_read_only(s)
    assert old.api() == before and new.api() == after
    print("Rotation, retired message rejection, receipt cutoff and read-only replay passed")


if __name__ == "__main__":
    def baseline(s, apps):
        if len(sys.argv) > 1:
            s.current = apps[0].command[2]
            apps[0].command[2] = str(baseline_jar)

    baseline_jar = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else None
    with running(configure=baseline) as stack:
        if baseline_jar:
            legacy = purchase(stack)
            snapshot = legacy.api()
            # Account for the additive EVID-85 projection and compare every legacy field unchanged.
            snapshot["expired"] = False
            for event in snapshot["events"]:
                if event["eventType"] == "EXEC_RESULT":
                    event.update(receivedAfterRevocation=False, reportedExecutionRelativeToRevocation="NOT_REVOKED_AT_RECEIPT")
            for proposal in snapshot["proposals"]:
                request = next(e for e in snapshot["events"] if e["id"] == proposal["id"])
                latest = request["latestVerdictEventId"]
                signed = next((e["output"] for e in snapshot["events"] if e["id"] == latest), None)
                proposal.update(executionStatus="RECEIPTED" if proposal["executed"] else "UNKNOWN",
                                latestVerdictEventId=latest, latestSignedAssessment=signed,
                                currentAssessment=proposal["assessment"])
            stack.apps["Platform"].command[2] = stack.current
            stack.restart("Platform")
            assert legacy.api() == snapshot
        rotate(stack)
        if baseline_jar:
            assert legacy.api() == snapshot
