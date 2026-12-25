"""Assertions on the backend graph, including the isolated unknown-contract fixture."""
import json
import time
from uuid import uuid4
from scripts.integration.wire60 import digest, verified, exchange


def reachable(report, event, field):
    graph = report["fieldGraph"]
    nodes = {n["id"]: n for n in graph["nodes"]}
    assert len(nodes) == len(graph["nodes"])
    incoming = {}
    for edge in graph["edges"]:
        assert edge["source"] in nodes and edge["target"] in nodes
        incoming.setdefault(edge["target"], []).append(edge)
    work = [event["id"] + ":OUTPUT:" + field]
    seen = {}
    edges = []
    while work:
        key = work.pop()
        if key in seen:
            continue
        seen[key] = nodes[key]
        for edge in incoming.get(key, []):
            edges.append(edge)
            work.append(edge["source"])
    return list(seen.values()), edges, [i for i in graph["issues"] if i["target"] in seen]


def verify_graph(user, report, meeting, name):
    events = report["events"]
    by_id = {e["id"]: e for e in events}
    for event in events:
        if event["eventType"] == "EXEC_REQ":
            for line in event["lineage"]:
                if line["state"] == "PARAMETER_DRIFT":
                    _, edges, issues = reachable(report, event, line["field"])
                    assert any(e["meaning"] == "EXPECTED" for e in edges)
                    assert any(i["reason"] == "RESULT_DRIFT" for i in issues)
        if event["eventType"] != "EXEC_RESULT":
            continue
        if meeting:
            for field in ("start", "end"):
                nodes, edges, issues = reachable(report, event, field)
                assert not issues and all(e["meaning"] == "DECLARED" for e in edges if e["kind"] == "COMPUTED_FROM")
                used = next(e["used"] for e in events if e["eventType"] == "RETURN" and e["action"] == "SCHEDULE")
                assert {n["eventId"] for n in nodes if n["field"] == "busy"} == set(used)
                assert {n["field"] for n in nodes if n["position"] == "PARAMETER"} == {"durationMinutes","windowStart","windowEnd"}
                if field == "start" and name == "STANDARD":
                    print("Calendar", [(by_id[n["eventId"]]["eventNo"],n["field"]) for n in nodes],flush=True)
        elif event["action"] == "EXEC_PAY":
            nodes, edges, issues = reachable(report,event,"amountMinor")
            assert not issues and len(nodes) == 12 and len(edges) == 11
            decision = next(e for e in events if e["eventType"] == "RETURN" and e["action"] == "COMPARE"
                            and e["id"] in {n["eventId"] for n in nodes})
            witnesses = [n for n in nodes if n["position"] == "WITNESS"]
            assert {n["field"] for n in witnesses} == {"priceMinor","shippingMinor","discountMinor"}
            assert all(n["eventId"] == decision["selected"] and n["agentId"] == "Merchant" for n in witnesses)
            assert sum(e["kind"] == "SELECTED_FROM" for e in edges) == 1
            assert sum(e["kind"] == "COMPUTED_FROM" for e in edges) == 3
            assert sum(e["kind"] == "WITNESSED_BY" for e in edges) == 3
            params = [n for n in reachable(report,event,"payee")[0] if n["position"] == "PARAMETER"]
            assert len(params)==1 and by_id[params[0]["eventId"]]["eventType"]=="ACCEPT" and params[0]["agentId"]=="Orchestrator"
            order = reachable(report,event,"orderId")[0]
            assert len(order)==3 and any(n["field"]=="executionId" and by_id[n["eventId"]]["action"]=="EXEC_ORDER" for n in order)
            if name == "STANDARD":
                path = f"/trace-api/events/{event['id']}/trace-report?field=amountMinor"
                assert json.loads(exchange(user.stack.base+18,path,browser=user.browser))["fieldGraph"] == report["fieldGraph"]
                exchange(user.stack.base+18,path+"Unknown",browser=user.browser,expected=404)
                exchange(user.stack.base+18,path+"&fieldEvent="+str(uuid4()),browser=user.browser,expected=404)
                print("Payment DAG",[(by_id[n["eventId"]]["eventNo"],n["position"],n["field"]) for n in nodes],flush=True)


def probe_output():
    def item(origin,*refs,sensitive=False):
        return dict(type="text",origin=origin,optional=True,sensitive=sensitive,**({"from":refs} if refs else {}))
    return dict(outcome=item("copied","CHECK.error"),tally=item("computed","CHECK.error","CHECK.error"),restored=item("copied","PRINT.copies"),again=item("copied","CHECK.restored"),
                alias=item("copied","PRINT.note"),note=item("generated",sensitive=True),
                ambiguous=item("copied","CHECK.note"),mirror=item("copied","self.ambiguous"),
                raw=item("generated"),left=item("copied","self.raw"),right=item("computed","self.raw"),
                total=item("computed","self.left","self.right","CHECK.raw"),
                gap=item("computed","ABSENT.value","input.absent","self.note","CHECK.absent"),
                downstream=item("copied","CHECK.gap"))


def verify_branches(stack,post,snapshot,check,result):
    def send(content, inputs):
        attempt = str(uuid4())
        ticket, _ = post("Orchestrator","call-intent","calls",check | dict(attemptId=attempt, inputs=[
            dict(event=k,fields=fields) for k,fields in inputs.items()]))
        reply, raw = post("Probe","agent-result","results",result | dict(attemptId=attempt,
            ticketDigest=digest(ticket), content=content, used=list(inputs),completedAt=int(time.time()*1000)))
        post("Orchestrator","call-ack","acks",dict(taskId=check["taskId"], attemptId=attempt,
             ticketDigest=digest(ticket),resultDigest=digest(raw)))
        return verified(stack.platform,"result-receipt",reply)["eventId"]

    failure=send(dict(error="NO_DATA"),{})
    reusing=send(dict(outcome="NO_DATA", tally="1"),{failure:dict(error="NO_DATA")})
    candidates = {send(dict(note="sealed-"+v,raw=v),{}):dict(note="sealed-"+v,raw=v) for v in ["one","two"]}
    merged=send(dict(ambiguous="sealed-one",mirror="sealed-one",raw="x",left="x",right="y",total="z",gap="g"),candidates)
    downstream=send(dict(downstream="g"),{merged:dict(gap="g")})
    report=snapshot()
    assert "sealed-" not in json.dumps(report)
    rows={e["id"]:e for e in report["events"]}
    for key, state in [("outcome","VERIFIED"),("tally","DECLARED")]:
        nodes,edges,issues=reachable(report,rows[reusing],key)
        assert len(nodes)==2 and len(edges)==1 and not issues
        assert nodes[1]["eventId"]==failure and nodes[1]["position"]=="FAILURE"
        assert nodes[1]["value"]=="NO_DATA" and nodes[1]["agentId"]=="Probe"
        assert next(f for f in rows[reusing]["lineage"] if f["field"]==key)["state"]==state
    assert not any(e["id"] in report["gaps"] for e in rows.values() if e["attemptId"]==rows[failure]["attemptId"])
    nodes,edges,issues=reachable(report,rows[merged],"mirror")
    assert len(nodes)==4 and all(n["sensitive"] and n["value"] is None for n in nodes)
    assert sum(e["meaning"]=="CANDIDATE" for e in edges)==2 and issues[0]["reason"]=="AMBIGUOUS_COPY"
    nodes,edges,issues=reachable(report,rows[merged],"total")
    assert not issues and len(nodes)==6 and len(edges)==6
    nodes,edges,issues=reachable(report,rows[downstream],"downstream")
    assert len(nodes)==2 and len(edges)==1 and edges[0]["meaning"]=="MATCHED"
    assert {i["reason"] for i in issues}=={"MISSING_RESULT","MISSING_FIELD","MISSING_PARAMETER","MISSING_SELF"}
    assert {i["reference"] for i in issues}=={"ABSENT.value","CHECK.absent","input.absent","self.note"}
    print("Ambiguous sensitive copies, same-event diamond and missing calculation references passed",flush=True)
    return merged


def fixture_browser(stack, browser, task, event, probe="print-fields"):
    """Pass the ephemeral owner session only through a private pipe to the local browser."""
    from urllib.request import HTTPCookieProcessor
    import subprocess
    from scripts.local.local_stack import processes
    from scripts.integration.wire60 import ready, stop
    jar, = [h.cookiejar for h in browser.handlers if isinstance(h, HTTPCookieProcessor)]
    cookies = [dict(name=c.name,value=c.value,path=c.path,domain=c.domain) for c in jar]
    stack.ui = stack.base + 19
    app = next(a for a in processes(stack, True) if a.name == "Vite-trace")
    server = subprocess.Popen(app.command, cwd=app.cwd, env=app.env)
    try:
        ready(server, app.port, app.health)
        fixture = dict(port=app.port, task=task, event=event, cookies=cookies)
        subprocess.run(["node", f"external/{probe}.mjs"], cwd=app.cwd, check=True, text=True,
                       input=json.dumps(fixture), timeout=55)
    finally:
        stop(server)
