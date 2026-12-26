"""An independent entry, proposer and executor unknown to platform code."""
from base64 import b64decode, b64encode
import json
from scripts.integration.wire60 import handoff
import sys
import subprocess
import time
from uuid import uuid4

from scripts.trace.backward_trace import trace
from scripts.trace.drift_analysis import probe_fields, signed_branches, analysis
from scripts.settlement.verdict_binding import restart_read_only
from scripts.trace.field_provenance import verify_print, verify_relay, verify_fields
from scripts.trace.field_graph import probe_output, verify_branches, fixture_browser
from scripts.local.local_stack import generate
from scripts.integration.manifest_test import running
from scripts.integration.wire60 import client, digest, exchange, sign, test_psql, verified


def uid():
    return str(uuid4())


def setup(stack):
    actions = {
        "Intake": dict(name="DESCRIBE", kind="declare"),
        "Probe": dict(name="CHECK", kind="query", timeoutMs=1000, retry=1, output=probe_output() | probe_fields()),
        "Designer": dict(name="PRINT", kind="propose", output={
            "link":dict(type="text", origin="copied", optional=True, **{"from":["CHECK.value"]}),
            "copies": dict(type="integer", origin="generated"), "note": dict(type="text", sensitive=True,
                                                                              origin="generated")}),
        "Press": dict(name="STAMP", kind="execute", executes="PRINT",
                      accepts=[dict(action="PRINT")], output={
                          "copies": dict(type="integer", origin="copied", **{"from": ["PRINT.copies"]}),
                          "note": dict(type="text", origin="copied", sensitive=True, **{"from": ["PRINT.note"]}),
                          "executionId": dict(type="uuid", origin="generated")})}
    install_contracts(stack, actions)


def install_contracts(stack, actions, policies=None):
    stack.contracts = {}
    for name, action in actions.items():
        generate(stack.identities / name)
        public = (stack.identities / name / "platform.pub").read_bytes()
        contract = json.dumps(dict(contractVersion=1, agentId=name, reporter="adapter", actions=[action], **(policies or {}).get(name, {}))).encode()
        stack.contracts[name] = b64encode(contract).decode()
        for directory, raw, ext in [("keys", public, ".pub"), ("contracts", contract, ".json")]:
            target = stack.identities / "agents" / name / directory
            target.mkdir(parents=True)
            (target / (digest(raw) + ext)).write_bytes(raw)


def test(s):
    def post(actor, kind, path, data, status=200):
        raw = sign(s.identities / actor, data, kind)
        return exchange(s.evidence, "/v1/evidence/" + path, raw, expected=status), raw

    now = int(time.time() * 1000)
    for name, contract in s.contracts.items():
        post(name, "agent-manifest", "manifests", dict(agentId=name, contract=contract, manifestVersion=1,
             protocolVersions=[60], issuedAt=now, expiresAt=now + 600000))
    browser = client()
    text = "  请印两张\n"
    submit = json.loads(exchange(s.api, "/api/tasks", dict(originalRequest=text, entryAgent="Intake"), browser))
    handoff(s, browser)
    first = verified(s.platform, "mandate", b64decode(submit["mandate"]))
    task = submit["taskId"]
    path = "/api/tasks/" + task
    assert first["requestText"] == text and first["audience"] == "Intake"
    g = dict(actions=["PRINT"], limits={"PRINT.copies": {"max": 2}}, reconfirm=[], maxExecutions={"PRINT": 1})
    data = dict(taskId=task, mandateId=first["mandateId"], version=1, reason=None, supersedes=None,
                requestDigest=digest(text.encode()), goal="打印", plan=["Extra"], facts={}, keyFields=["PRINT.copies"],
                requestedGrant=g)
    post("Orchestrator", "task-declaration", "declarations", data, 403)
    _, declaration = post("Intake", "task-declaration", "declarations", data)
    intent = dict(taskId=task, attemptId=uid(), action="PRINT", callee="Designer", parameters={}, inputs=[],
                  retryOf=None, mandate=submit["mandate"])
    post("Orchestrator", "call-intent", "calls", intent, 403)
    exchange(s.api, path + "/confirm", dict(version=1, declarationDigest="0"*64), browser, 409)
    run = json.loads(exchange(s.api, path + "/confirm", dict(version=1, declarationDigest=digest(declaration)), browser))
    p = verified(s.platform, "mandate", b64decode(run["mandate"]))
    assert p["audience"] == "Orchestrator" and p["requestText"] is None
    post("Intake", "task-declaration", "declarations", data | dict(mandateId=p["mandateId"]), 403)
    post("Orchestrator", "call-intent", "calls", intent, 403)
    intent["mandate"] = run["mandate"]
    post("Intake", "call-intent", "calls", intent, 403)
    ticket, _ = post("Orchestrator", "call-intent", "calls", intent)
    content = dict(copies="2", note="withheld-material")
    result = dict(taskId=task, attemptId=intent["attemptId"], ticketDigest=digest(ticket), used=[], selected=None,
                  content=content, completedAt=int(time.time()*1000), witness=None)
    post("Designer", "agent-result", "results", result | dict(content={"copies": "02"}), 400)
    receipt, raw = post("Designer", "agent-result", "results", result)
    request = verified(s.platform, "result-receipt", receipt)["eventId"]
    def assessment():
        return json.loads(exchange(s.api, path + "/intent-view", browser=browser))["proposals"][0]["assessment"]

    assert assessment()["value"] == "INCOMPLETE"
    post("Orchestrator", "call-intent", "calls", intent | dict(attemptId=uid(), inputs=[dict(event=uid(), fields={})]), 400)
    attempt = uid()
    ticket, _ = post("Orchestrator", "call-intent", "calls", intent | dict(attemptId=attempt, callee="Press",
                     action="STAMP", inputs=[dict(event=request, fields=content)]))
    binding = verified(s.platform, "call-ticket", ticket)
    query = dict(taskId=task, attemptId=attempt, requestId=request, ticketDigest=digest(ticket),
                 requestDigest=binding["requestDigest"])
    pending, _ = post("Press", "conclusion-request", "conclusions", query | dict(nonce=uid()))
    assert verified(s.platform, "conclusion", pending)["reasonCode"] == "INCOMPLETE"
    post("Orchestrator", "call-ack", "acks", dict(taskId=task, attemptId=intent["attemptId"],
                                                 ticketDigest=result["ticketDigest"], resultDigest=digest(raw)))
    answer, _ = post("Press", "conclusion-request", "conclusions", query | dict(nonce=uid()))
    conclusion = verified(s.platform, "conclusion", answer)
    assert conclusion["value"] == "TRUSTED"
    proof = query | dict(action="STAMP", authorizationId=p["authorizationId"], authorizationVersion=1,
                         parameters=content, executionId=uid(), executedAt=int(time.time()*1000),
                         conclusionDigest=digest(answer))
    ack, _ = post("Press", "execution-receipt", "executions", proof)
    assert verified(s.platform, "execution-ack", ack)["executionId"] == proof["executionId"]
    post("Press", "execution-receipt", "executions", proof | dict(executionId=uid()), 409)
    rejected, _ = post("Press", "conclusion-request", "conclusions", query | dict(nonce=uid()))
    assert verified(s.platform, "conclusion", rejected)["reasonCode"] == "EXECUTION_CONFLICT"
    post("Press", "conclusion-request", "conclusions", query | dict(nonce=uid()), 409)
    assert assessment()["reasonCode"] == "EXECUTION_CONFLICT"

    def snapshot():
        return json.loads(exchange(s.api, path + "/intent-view", browser=browser))

    # A silent attempt, followed by an answered retry which explicitly used none of its inputs.
    check = intent | dict(attemptId=uid(), callee="Probe", action="CHECK", inputs=[dict(event=request, fields={})])
    silent, _ = post("Orchestrator", "call-intent", "calls", check)
    original = verified(s.platform, "call-ticket", silent)["eventId"]
    assert trace(s, browser, snapshot(), original)["gaps"] == [dict(eventId=original, reason="PENDING")]
    time.sleep(1.05)
    assert trace(s, browser, snapshot(), original)["gaps"] == [dict(eventId=original, reason="UNKNOWN")]
    retry = check | dict(attemptId=uid(), retryOf=original)
    ticket, _ = post("Orchestrator", "call-intent", "calls", retry)
    reply, raw = post("Probe", "agent-result", "results", result | dict(attemptId=retry["attemptId"],
                      ticketDigest=digest(ticket), content={}, completedAt=int(time.time()*1000)))
    post("Orchestrator", "call-ack", "acks", dict(taskId=task, attemptId=retry["attemptId"],
                                                 ticketDigest=digest(ticket), resultDigest=digest(raw)))
    key = verified(s.platform, "result-receipt", reply)["eventId"]
    verify_relay(s, post, snapshot, check, result, request, content)
    merged = verify_branches(s, post, snapshot, check, result)
    drift_root, drift_before, extra_requests, private = signed_branches(s,browser,post,check,result)
    before = snapshot()
    verify_fields(before, "PRINT", False)
    reused=next(e for e in before["events"] if "outcome" in e.get("content",{}))
    assert not trace(s,browser,before,reused["id"])["gaps"]
    assert json.loads(exchange(s.api,path+"/graph",browser=browser)) == before
    check_graph = trace(s, browser, before, key)
    assert original in check_graph["ancestorEventIds"] and not check_graph["gaps"]
    assert request in check_graph["sideBranchEventIds"]
    assert dict(source=request, target=key, kind="UNUSED") in check_graph["relations"]
    execution, = [e["id"] for e in before["events"] if e["eventType"] == "EXEC_RESULT"]
    rows = {e["id"]: e for e in before["events"]}
    verify_print(before, rows[request], rows[execution])
    saved = trace(s, browser, before, execution)
    restart_read_only(s)
    view = exchange(s.api, path + "/intent-view", browser=browser)
    assert b"withheld-material" not in view
    report = json.loads(view)
    grant, = report["authorizationHistory"]
    assert grant["declarationVersion"] == 1 and grant["missingAgents"] == ["Extra"]
    assert grant["receiptEventIds"] == [execution] and grant["proposalEventIds"] == [request,*extra_requests]
    assert grant["userRequestEventId"] == report["events"][0]["id"]
    assert report["missingAgents"] == ["Extra"] and report["proposals"][0]["executed"]
    assert "sealed-" not in json.dumps(report)
    assert analysis(s,browser,drift_root,"totalValue") == drift_before
    analysis(s,browser,private)
    assert report == before and trace(s, browser, report, execution) == saved
    assert request in saved["ancestorEventIds"] and key in saved["sideBranchEventIds"]
    v1, v2, v3 = [e for e in report["events"] if e["eventType"] == "VERDICT"]
    assert [v["conclusion"]["conclusionDigest"] for v in (v1, v2, v3)] == list(map(digest, (pending, answer, rejected)))
    assert v2["id"] in saved["ancestorEventIds"] and {v1["id"],v3["id"]} <= set(saved["supportingEventIds"])
    assert v2["conclusion"]["conclusionId"] == conclusion["conclusionId"]
    assert v2["conclusion"]["nonce"] == conclusion["nonce"]
    assert v2["conclusion"]["expiresAt"] < int(time.time()*1000)
    assert report["proposals"][0]["assessment"]["reasonCode"] == "EXECUTION_CONFLICT"
    assert report["proposals"][0]["executionStatus"] == "CONFLICT"
    assert report["proposals"][0]["currentAssessment"]["reasonCode"] == "EXECUTION_CONFLICT"
    assert any(e["eventType"] == "CONFLICT" and e["id"] in saved["supportingEventIds"] for e in report["events"])
    print("Print verdicts", [(e["eventNo"], e["output"]["reasonCode"]) for e in (v1,v2,v3)], "bound",v2["eventNo"])
    assert dict(source=request, target=execution, kind="DATA") in saved["relations"]
    proposal = trace(s, browser, report, request)
    assert execution in proposal["sideBranchEventIds"]
    assert [e["eventType"] for e in report["events"] if e["id"] in proposal["ancestorEventIds"]] == [
        "ROOT", "DECLARE", "AUTHORIZE", "DELEGATE", "ACCEPT"]
    assert snapshot() == before
    exchange(s.base+18, f"/trace-api/events/{uid()}/trace-report", browser=browser, expected=404)
    exchange(s.api, path + "/intent-view", browser=client(), expected=400)
    assert s.sql(f"select count(distinct salt) from evidence_salts where task_id='{task}' and event_id in ('{request}','{execution}')") == "2"
    assert s.sql(f"select count(distinct salt) from evidence_salts where task_id='{task}'") == "7"
    print("Independent entry, unknown task, sensitive data and cross-process verification passed", flush=True)
    if "--browser" in sys.argv:
        fixture_browser(s, browser, task, merged)
    tamper(s, task, browser, execution)


def tamper(s, task, browser, execution):
    assert s.schema.startswith("isolated_") and s.schema[9:].isalnum()
    for table, field, bad, key in [
        ("tasks", "original_request", "'modified'", "id"),
        ("task_declarations", "raw_body", "decode('abcd','hex')", "task_id"),
        ("authorizations", "allowed_actions", "ARRAY[]::text[]", "task_id"),
        ("execution_events", "output_summary", """'{"copies":"5"}'::jsonb""", "id"),
        ("task_contracts", "frozen_manifest", "NULL", "agent_id"),
        ("task_contracts", "digest", "NULL", "agent_id")]:
        where = f"task_id='{task}'"
        if table == "tasks":
            where = f"id='{task}'"
        if table == "execution_events":
            where += " AND event_type='EXEC_REQ'"
        cmd = test_psql()
        backup = "backup_" + uuid4().hex
        switch = f"set search_path to {s.schema};"
        save = f"create table {backup} as select * from {table} where {where};"
        update = f"update {table} set {field}={bad} where {where};"
        restore = f"update {table} a set {field}=b.{field} from {backup} b where a.{key}=b.{key};"
        if table == "task_contracts" and field == "digest":
            update, restore = f"delete from {table} where {where};", f"insert into {table} select * from {backup};"
        subprocess.run(cmd + ["-c", switch + save + update], check=True)
        path = f"/api/tasks/{task}/graph"
        try:
            exchange(s.api, path, browser=browser, expected=422)
            exchange(s.base+18, f"/trace-api/events/{execution}/trace-report", browser=browser, expected=422)
        finally:
            subprocess.run(cmd + ["-c", switch + restore + f"drop table {backup}"], check=True)
        assert json.loads(exchange(s.api, path, browser=browser))["integrity"]["trusted"]
        print("tampering rejected", table, flush=True)


if __name__ == "__main__":
    with running(setup=setup) as stack:
        test(stack)
