"""Exercise event-local differences on authenticated protocol-60 input and result messages."""
import json
import time
import sys
from uuid import uuid4

from scripts.integration.wire60 import digest, exchange, verified


def probe_fields():
    def ref(origin, *names):
        return dict(type="text", origin=origin, optional=True, **{"from": list(names)})
    return dict(value=ref("copied", "CHECK.raw"), renamed=ref("copied", "CHECK.value"),
                duplicate=ref("copied", "self.value"), local=ref("copied", "self.duplicate"),
                totalValue=ref("computed", "CHECK.value"), picked=ref("selected", "CHECK.value"),
                manual=ref("copied", "input.seed"), privateCopy=ref("copied", "CHECK.note"))


def analysis(s, browser, event, field=None):
    path = f"/trace-api/events/{event}/trace-report" + (f"?field={field}" if field else "")
    raw = exchange(s.base+18, path, browser=browser)
    assert all(marker not in raw for marker in (b"private-new", b"private-old", b"private-sent", b"withheld-material"))
    return json.loads(raw)["driftAnalysis"]


def signed_branches(s, browser, post, check, result):
    calls = {}
    def send(content, inputs=None, used=None, selected=None, proposal=False):
        inputs = inputs or {}
        attempt = str(uuid4())
        intent = check | dict(attemptId=attempt, parameters={"seed":"2"},
                               inputs=[dict(event=k, fields=v) for k,v in inputs.items()])
        if proposal:
            intent.update(action="PRINT", callee="Designer")
        ticket, _ = post("Orchestrator", "call-intent", "calls", intent)
        reply, raw = post(intent["callee"], "agent-result", "results", result | dict(
            attemptId=attempt, ticketDigest=digest(ticket), content=content,
            used=list(inputs) if used is None else used, selected=selected, completedAt=int(time.time()*1000)))
        post("Orchestrator","call-ack","acks",dict(taskId=check["taskId"], attemptId=attempt,
             ticketDigest=digest(ticket),resultDigest=digest(raw)))
        event = verified(s.platform,"result-receipt",reply)["eventId"]
        if "--measure" in sys.argv:
            calls[event] = verified(s.platform,"call-ticket",ticket)["eventId"]
        return event

    original = send(dict(raw="2"))
    values = []
    for transferred, actual, stages, outcome in [
        ("2","3",["RESULT"],"CHANGED"), ("3","3",["TRANSFER"],"REPEATED"),
        ("3","2",["TRANSFER"],"RESTORED"), ("3","4",["TRANSFER","RESULT"],"CHANGED_AGAIN")]:
        key = send(dict(value=actual), {original:dict(raw=transferred)})
        values.append(key)
        graph = analysis(s,browser,key)
        observed = graph["observations"]
        assert [o["stage"] for o in observed] == stages
        assert graph["firstDrifts"] == [observed[0]["id"]]
        assert all((o["original"],o["forwarded"],o["actual"],o["outcome"]) == ("2",transferred,actual,outcome)
                   for o in observed)
        assert observed[0]["signer"] == ("Probe" if stages[0]=="RESULT" else "Orchestrator")
    a,b,restored,d = values
    normal = send(dict(value="2"),{original:dict(raw="2")})
    unused = send(dict(raw="7"),{original:dict(raw="9")},used=[])
    other = analysis(s,browser,unused)
    assert other["callDifferences"] and not other["firstDrifts"] and not other["affectedFields"]
    chosen = send(dict(picked="2"),{a:dict(value="3"),normal:dict(value="2")},selected=normal)
    assert not analysis(s,browser,chosen)["observations"]
    merged = send(dict(totalValue="10"),{a:dict(value="3"),b:dict(value="3")})
    renamed = send(dict(renamed="3"),{b:dict(value="3")})
    local = send(dict(local="6", duplicate="5",value="3"),{original:dict(raw="2")})
    self_path = analysis(s,browser,local,"local")
    assert len(self_path["firstDrifts"])==1 and len(self_path["observations"])==3
    assert self_path["observations"][0]["resultField"] == "value"
    assert not analysis(s,browser,normal)["firstDrifts"]
    private = send(dict(note="private-old"))
    changed = send(dict(privateCopy="private-new"),{private:dict(note="private-sent")})
    hidden = analysis(s,browser,changed)
    assert len(hidden["observations"])==2 and all(o["sensitive"] and
            all(o[k] is None for k in ("original","forwarded","actual")) for o in hidden["observations"])
    param = send(dict(manual="3"))
    assert analysis(s,browser,param)["observations"][0]["original"] == "2"
    requests = [send(dict(copies="1",note="withheld-material",link="3"),
                     {b:dict(value="3")},proposal=True) for _ in range(2)]
    report = analysis(s,browser,merged,"totalValue")
    assert len(set(report["firstDrifts"]))==2
    assert set(report["affectedExecutions"]) == set(requests)
    impacts = {(x["nodeId"],x["mode"]) for x in report["affectedFields"]}
    assert (merged+":OUTPUT:totalValue","DECLARED") in impacts
    assert (renamed+":OUTPUT:renamed","VALUE") in impacts
    assert not any(k.split(":")[0] in (normal,chosen,original,restored,d) for k,_ in impacts)
    assert analysis(s,browser,requests[0],"link")["affectedExecutions"] == requests
    assert not analysis(s,browser,requests[0],"copies")["firstDrifts"]
    assert report == analysis(s,browser,merged,"totalValue")
    print("Signed drift triples, parallel inputs, selection, self, aliases, privacy and two proposals passed",flush=True)
    if "--measure" in sys.argv:
        from scripts.experiments.drift import compare
        compare(s,browser,calls,values,merged,renamed,chosen,unused,normal,local,changed,requests)
    return merged, report, requests, changed


def mismatched_execution(payment, ask):
    """A refusal for extra parameters has no comparable field. A changed forwarded value does."""
    from scripts.integration.wire60 import sign
    user, stack = payment.user, payment.s
    for extra in (True, False):
        fields = payment.target["content"].copy()
        if not extra:
            fields["payee"] = "changed"
        intent = dict(taskId=user.id, attemptId=str(uuid4()), action="EXEC_PAY", callee="Merchant",
                      mandate=payment.permit, inputs=[dict(event=payment.target["id"], fields=fields)],
                      parameters={"additional":"text"} if extra else {}, retryOf=None)
        ticket = exchange(stack.evidence,"/v1/evidence/calls",sign(stack.identities/"Orchestrator",intent,"call-intent"))
        t = verified(stack.platform,"call-ticket",ticket)
        answer = ask(dict(taskId=user.id,attemptId=t["attemptId"],requestId=payment.target["id"],
                          ticketDigest=digest(ticket),requestDigest=t["requestDigest"]))
        assert verified(stack.platform,"conclusion",answer)["reasonCode"] == "PARAMETER_DRIFT"
        verdict = next(e for e in user.api()["events"] if e["eventType"]=="VERDICT" and e["attemptId"]==t["attemptId"])
        report = analysis(stack,user.browser,verdict["id"])
        assert report["unlocalizedVerdict"] == extra
        if extra:
            assert not report["firstDrifts"] and not report["observations"]
        else:
            obs, = report["observations"]
            assert obs["stage"]=="TRANSFER" and obs["eventId"]==t["eventId"]
            assert obs["resultEventId"] is None and report["affectedCalls"]==[t["eventId"]]
    print("Execution registration mismatch distinguished from a reason-only verdict",flush=True)
