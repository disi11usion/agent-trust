"""Freeze incompatible action types on either side of a configuration restart."""
from base64 import b64decode, b64encode
import json
import time

from scripts.integration.manifest_test import running
from scripts.integration.key_retirement import retire
from scripts.integration.scenarios60 import User
from scripts.integration.unknown_task import install_contracts, uid
from scripts.integration.wire60 import digest, exchange, sign, verified
from scripts.settlement.verdict_binding import restart_read_only


def setup(s):
    install_contracts(s, {"Source": dict(name="MEASURE", kind="query", timeoutMs=30000,
                      output=dict(value=dict(type="integer", origin="generated")))})


def verify(s):
    def post(actor, kind, route, data, status=200):
        raw = sign(s.identities / actor, data, kind)
        return exchange(s.evidence, "/v1/evidence/" + route, raw, expected=status), raw

    def publish(raw, status=200):
        now = int(time.time()*1000)
        post("Source", "agent-manifest", "manifests", dict(agentId="Source", contract=b64encode(raw).decode(),
             manifestVersion=1, protocolVersions=[60], issuedAt=now, expiresAt=now+600000), status)

    def register(user, mandate, status=200):
        attempt = uid()
        ticket, _ = post("Orchestrator", "call-intent", "calls", dict(taskId=user.id, attemptId=attempt,
            mandate=mandate, callee="Source", action="MEASURE", parameters={}, inputs=[], retryOf=None), status)
        return dict(taskId=user.id, attemptId=attempt, ticketDigest=digest(ticket))

    def finish(call, value, status=200):
        reply, result = post("Source", "agent-result", "results", call | dict(used=[], selected=None,
            witness=None, content=dict(value=value), completedAt=int(time.time()*1000)), status)
        if status == 200:
            post("Orchestrator", "call-ack", "acks", call | dict(resultDigest=digest(result)))
            return verified(s.platform, "result-receipt", reply)["eventId"]

    directory = s.identities / "agents/Source"
    first = b64decode(s.contracts["Source"])
    publish(first)
    old = User(s)
    run = old.confirm()["mandate"]
    pending = register(old, run)
    second = first.replace(b'"integer"', b'"text"')
    (directory / "contracts" / (digest(second) + ".json")).write_bytes(second)
    (directory / "current").write_text(digest(second) + "\n")
    s.restart("Platform")
    publish(first, 403)
    assert "Source" not in [a["agentId"] for a in json.loads(exchange(s.api, "/api/agents"))]
    publish(second)
    register(old, run, 403)
    finish(pending, "changed", 400)
    prior = finish(pending, "17")
    new = User(s)
    latest = finish(register(new, new.confirm()["mandate"]), "changed")
    views = []
    for user, event, contract in [(old, prior, first), (new, latest, second)]:
        assert s.sql(f"select digest from task_contracts where task_id='{user.id}' and agent_id='Source'") == digest(contract)
        path = f"/trace-api/events/{event}/trace-report"
        views.append((user, path, json.loads(exchange(s.base+18, path, browser=user.browser))))
    (directory / "current").write_text(digest(first))
    # Remove only the disposable second configuration. Replay must parse its database original.
    (directory / "contracts" / (digest(second) + ".json")).unlink()
    s.restart("Platform")
    publish(second, 403)
    publish(first)
    # Both revisions must remain independently verifiable after their signing key retires.
    retire(s, "Source", int(time.time() * 1000))
    restart_read_only(s)
    for user, path, report in views:
        assert json.loads(exchange(s.base+18, path, browser=user.browser)) == report
    print("Integer and text contract switch, ticket completion, rollback, retirement and offline reports passed")


if __name__ == "__main__":
    with running(setup=setup) as stack:
        verify(stack)
