"""Signed, domain-independent missing transfer. Optionally create a receipt with the pre-fix JAR."""
from base64 import b64decode
import json
from pathlib import Path
import argparse
import time

from scripts.integration.manifest_test import running
from scripts.integration.unknown_task import install_contracts, uid
from scripts.integration.wire60 import client, digest, exchange, handoff, sign, verified
from scripts.settlement.verdict_binding import restart_read_only
from scripts.trace.field_graph import fixture_browser


def setup(stack):
    def copied(action):
        return {"type": "integer", "origin": "copied", "from": [action + ".value"]}

    install_contracts(stack, {
        "Intake": dict(name="DESCRIBE", kind="declare"),
        "Source": dict(name="QUOTE", kind="query", timeoutMs=1000, retry=0,
                       output=dict(value=dict(type="integer", origin="generated"))),
        "Requester": dict(name="ORDER", kind="propose", accepts=[dict(action="QUOTE")],
                          output=dict(value=copied("QUOTE"))),
        "Sink": dict(name="APPLY", kind="execute", executes="ORDER", accepts=[dict(action="ORDER")],
                     output=dict(value=copied("ORDER"), executionId=dict(type="uuid", origin="generated"))),
    })


def test(s, legacy, chrome):
    def post(actor, kind, path, data):
        raw = sign(s.identities / actor, data, kind)
        return exchange(s.evidence, "/v1/evidence/" + path, raw), raw

    now = int(time.time() * 1000)
    for name, contract in s.contracts.items():
        post(name, "agent-manifest", "manifests", dict(agentId=name, contract=contract, manifestVersion=1,
             protocolVersions=[60], issuedAt=now, expiresAt=now + 600000))
    browser = client()
    text = "记录数值"
    submit = json.loads(exchange(s.api, "/api/tasks", dict(originalRequest=text, entryAgent="Intake"), browser))
    handoff(s, browser)
    permit = verified(s.platform, "mandate", b64decode(submit["mandate"]))
    task = submit["taskId"]
    path = "/api/tasks/" + task
    grant = dict(actions=["ORDER"], limits={"ORDER.value": {"max": 2}}, reconfirm=[], maxExecutions={"ORDER": 1})
    _, raw = post("Intake", "task-declaration", "declarations",
                  dict(taskId=task, mandateId=permit["mandateId"], version=1, reason=None, supersedes=None,
                       requestDigest=digest(text.encode()), goal=text, plan=["Source", "Requester", "Sink"],
                       facts={}, keyFields=["ORDER.value"], requestedGrant=grant))
    run = json.loads(exchange(s.api, path + "/confirm", dict(version=1, declarationDigest=digest(raw)), browser))
    permit = verified(s.platform, "mandate", b64decode(run["mandate"]))
    content = dict(value="2")

    def call(actor, action, inputs):
        intent = dict(taskId=task, attemptId=uid(), action=action, callee=actor, parameters={}, inputs=inputs,
                      retryOf=None, mandate=run["mandate"])
        ticket, _ = post("Orchestrator", "call-intent", "calls", intent)
        common = dict(taskId=task, attemptId=intent["attemptId"], ticketDigest=digest(ticket))
        if action == "APPLY":
            return common | dict(requestDigest=verified(s.platform, "call-ticket", ticket)["requestDigest"])
        result = common | dict(used=[x["event"] for x in inputs], selected=None, content=content,
                               completedAt=int(time.time()*1000), witness=None)
        receipt, raw = post(actor, "agent-result", "results", result)
        post("Orchestrator", "call-ack", "acks", common | dict(resultDigest=digest(raw)))
        return verified(s.platform, "result-receipt", receipt)["eventId"]

    source = call("Source", "QUOTE", [])
    request = call("Requester", "ORDER", [dict(event=source, fields={})])

    def read(event):
        return json.loads(exchange(s.base+18, f"/trace-api/events/{event}/trace-report", browser=browser))

    proposal, = read(request)["proposals"]
    query = call("Sink", "APPLY", [dict(event=request, fields=content)]) | dict(requestId=request)
    answer, _ = post("Sink", "conclusion-request", "conclusions", query | dict(nonce=uid()))
    verdict = verified(s.platform, "conclusion", answer)
    if legacy:
        assert verdict["value"] == "TRUSTED"
        proof = query | dict(action="APPLY", authorizationId=permit["authorizationId"], authorizationVersion=1,
                             parameters=content, executionId=uid(), executedAt=int(time.time()*1000),
                             conclusionDigest=digest(answer))
        ack, _ = post("Sink", "execution-receipt", "executions", proof)
        assert verified(s.platform, "execution-ack", ack)["executionId"] == proof["executionId"]
    view = read(request)
    order, = [e for e in view["events"] if e["id"] == request]
    line, = order["lineage"]
    analysis = view["driftAnalysis"]
    print("read / signed / state / transfer / source / gaps / boundaries / first:",
          proposal["assessment"]["value"], verdict["value"], verdict["reasonCode"], line["state"], line["transfer"],
          line["provenance"]["kind"], [g["reason"] for g in view["backwardTrace"]["gaps"]],
          [b["reason"] for b in analysis["boundaries"]], analysis["firstDrifts"], flush=True)
    assert not proposal["canConfirm"]
    assert (line["state"], line["transfer"], line["provenance"]["kind"]) == ("VERIFIED", "MISSING", "UNRESOLVED")
    receipts = [e for e in view["events"] if e["eventType"] == "EXEC_RESULT"]
    if legacy:
        receipt, = receipts
        before = read(receipt["id"])
        s.apps["Platform"].command[2] = s.candidate
        # Upgrade the disposable schema before disabling Flyway on the verifier.
        s.restart("Platform")
        upgraded = read(receipt["id"])
        assert upgraded["integrity"] == before["integrity"]
        # Every legacy field must survive, including both original receipt timestamps.
        for previous, current in zip(before["events"], upgraded["events"], strict=True):
            if previous["eventType"] == "EXEC_RESULT":
                assert current == previous | dict(receivedAfterRevocation=False,
                    reportedExecutionRelativeToRevocation="NOT_REVOKED_AT_RECEIPT")
            else:
                assert current == previous
        for key in ("authorizationHistory", "authorizationContext", "fieldGraph", "driftAnalysis"):
            assert upgraded[key] == before[key], key
        before = upgraded
    else:
        assert proposal["assessment"] == dict(value="INCOMPLETE", reasonCode="INCOMPLETE")
        assert verdict["value"] == verdict["reasonCode"] == "INCOMPLETE" and not receipts
        before = read(next(e["id"] for e in view["events"] if e["eventType"] == "VERDICT"))
    restart_read_only(s)
    after = read(before["currentEventId"])
    for key in ("integrity", "events", "authorizationHistory", "authorizationContext", "fieldGraph", "driftAnalysis"):
        assert before[key] == after[key], key
    if legacy:
        assert after["proposals"][0]["assessment"]["value"] == "TRUSTED"
        assert after["proposals"][0]["latestSignedAssessment"]["value"] == "TRUSTED"
        assert after["proposals"][0]["currentAssessment"]["value"] == "INCOMPLETE"
        assert receipt["executionBinding"]["conclusionDigest"] == digest(answer)
    else:
        assert before["backwardTrace"] == after["backwardTrace"]
    for report in (after, read(request)):
        gap, = report["backwardTrace"]["gaps"]
        registration, = [e for e in report["events"] if e["eventType"] == "ACCEPT" and e["action"] == "ORDER"]
        assert gap == dict(eventId=request, reason="MISSING_TRANSFER", callEventId=registration["id"],
                           sourceEventId=source, field="value", reference="QUOTE.value")
        assert not report["driftAnalysis"]["observations"]
        assert [b["reason"] for b in report["driftAnalysis"]["boundaries"]] == ["MISSING_TRANSFER"]
    if chrome:
        fixture_browser(s, browser, task, after["currentEventId"], "missing-transfer")
    print("Public-key replay passed:", "historical receipt" if legacy else "incomplete verdict")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("baseline", type=Path, nargs="?")
    parser.add_argument("--browser", action="store_true")
    args = parser.parse_args()
    baseline = args.baseline.resolve(strict=True) if args.baseline else None

    def configure(stack, apps):
        if baseline:
            stack.candidate = apps[0].command[2]
            apps[0].command[2] = str(baseline)

    with running(setup=setup, configure=configure) as stack:
        test(stack, bool(baseline), args.browser)
