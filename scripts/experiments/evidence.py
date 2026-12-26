"""One signed history exercises shared limits, missing evidence, observation, replay and restart."""
from concurrent.futures import ThreadPoolExecutor
import subprocess
import sys

from scripts.experiments.metrics import aggregate, check_path, graph, timed, save, target
from scripts.experiments.peers import Scenario, setup, scope
from scripts.integration.manifest_test import running
from scripts.integration.unknown_task import uid
from scripts.integration.wire60 import digest, exchange, test_psql
from scripts.settlement.verdict_binding import restart_read_only
from scripts.trace.field_graph import fixture_browser


def exercise(s):
    demo = Scenario(s)
    team = demo.delegate(demo.root, "Team", 2, 6)
    for invalid in (dict(grant=scope(7)), dict(remainingDepth=2), dict(expiresAt=team[3]+1),
                    dict(authorizationVersion=2), dict(resources=["Team.QUOTE"]),
                    dict(delegatee="Orchestrator"), dict(taskId=uid())):
        demo.delegate(team, "Left", 0, 4, 404 if "taskId" in invalid else 403, **invalid)
    left, right = [demo.delegate(team, worker, 0, 4) for worker in ("Left","Right")]
    demo.delegate(left, "Right", 0, 2, 403)
    with ThreadPoolExecutor(8) as pool:
        a,b,c = pool.map(lambda agent: demo.call(left, agent, ack=agent!="C"), ["A","B","C"])
        inputs = [a,b,c]
        first = demo.call(left, "Buyer", inputs, "bad-actor")
        pending = demo.read(first["event"])["completeness"]
        assert pending["path"]["status"]=="COMPLETE" and pending["authorizationScope"]["status"]=="INCOMPLETE"
        issue, = pending["authorizationScope"]["issues"]
        assert issue["callee"]=="C" and not issue["onCausalPath"] and issue["disposition"]=="BLOCKING"
        assert pending["executionEligibility"]["value"]=="INCOMPLETE"
        demo.confirm()
        before = demo.read(first["event"])
        assert before["completeness"]["authorizationScope"]["status"]=="COMPLETE"
        assert c["event"] in before["backwardTrace"]["sideBranchEventIds"]
        assert before["completeness"]["executionEligibility"]["value"]=="TRUSTED"

        for mode in ("silent","receipt-only","PARTIAL","exclude","different","OUT_OF_SCOPE","UNAVAILABLE"):
            request = demo.call(left, "Strict", inputs, mode)
            report = demo.read(request["event"])
            assert report["completeness"]["executionEligibility"]["value"]=="INCOMPLETE"
            call = next(e for e in report["events"] if e["id"]==report["authorizationContext"]["callEventId"])
            data = call["inputEvidence"]
            assert (data["inputs"][0]["visibility"]=="CONFLICTING")== (mode in ("exclude","different"))
            assert report["backwardTrace"]["gaps"][0]["reason"]=="INPUT_PROOF"

        changed = demo.call(left, "Buyer", inputs, value="3")
        bad = demo.call(left, "Sink", [changed])
        assert demo.query(bad)[0]["reasonCode"]=="PARAMETER_DRIFT"
        second = demo.call(right, "Buyer", inputs)
        queries = [demo.call(parent, "Sink", [request]) for parent,request in [(left, first),(right,second)]]
        results = list(pool.map(demo.query, queries))
        assert sorted(v["reasonCode"] for v,_ in results)==["EXECUTION_LIMIT","VERIFIED"]
        winner, = [i for i,(v,_) in enumerate(results) if v["value"]=="TRUSTED"]
        assert demo.query(queries[winner])[0]["value"]=="TRUSTED"
        receipt = demo.settle(queries[winner], results[winner][1])

    exchange(s.api, demo.path+"/revoke", dict(version=1), demo.browser)
    demo.delegate(team,"Right",0,2,410)
    live = demo.read(receipt)
    assert live["completeness"]["executionEligibility"]["reasonCode"]=="REVOKED"
    assert live["completeness"]["executionEligibility"]["historicalVerdict"]["value"]=="TRUSTED"
    for query,child in zip(queries,(left,right)):
        event=next(e["id"] for e in live["events"] if e["eventType"]=="VERDICT" and e["attemptId"]==query["attemptId"])
        chain=demo.read(event)["completeness"]["delegationEventIds"]
        assert chain==[e["id"] for e in live["events"] if e["eventType"]=="SUBGRANT" and e["attemptId"] in (team[1],child[1])]
    assert len(live["completeness"]["delegationEventIds"])==2
    assert all(e["decision"]["status"]=="MATCH" for e in live["events"] if e["eventType"]=="VERDICT")
    assert [e for e in live["events"] if e["eventType"]=="EXEC_RESULT"][-1]["executionBinding"]["conclusionDigest"]==digest(results[winner][1])
    rejected = demo.read(changed["event"])
    assert rejected["driftAnalysis"]["firstDrifts"]
    print("Live",len(live["events"]),"events, two delegations, parallel sources, drift refusal, one execution",flush=True)
    if "--measure" in sys.argv:
        s.apps["Platform"].command.extend(["--logging.level.com.agenttrust.evidence.TraceTiming=DEBUG",
                                            "--logging.level.org.springframework.jdbc.core.JdbcTemplate=DEBUG"])
    def truth(report, order, execution=None):
        # The test chose A and B. C and the seven diagnostic calls never supplied an input.
        attempts = {demo.attempts[i["event"]] for i in (a,b,order)}
        grants = {team[1],left[1]}
        if execution:
            attempts.add(execution["attemptId"])
            grants.add([left,right][winner][1])
        ids = {e["id"] for e in report["events"]
               if e["eventType"] in ("ROOT","DECLARE","AUTHORIZE")
               or e["eventType"]=="SUBGRANT" and e["attemptId"] in grants
               or e["attemptId"] in attempts and e["eventType"] in
               ("DELEGATE","ACCEPT","INGEST","RETURN","EXEC_REQ","EXEC_RESULT")}
        if execution:
            ids.update(e["id"] for e in report["events"] if e.get("conclusion",{}).get("conclusionDigest")==digest(results[winner][1]))
        return check_path(report,ids)
    order = (first,second)[winner]
    counts = [truth(live,order,queries[winner]),truth(rejected,changed)]
    restart_read_only(s)
    for event, expected in [(receipt,live),(changed["event"],rejected)]:
        saved = demo.read(event)
        for key in ("integrity","events","backwardTrace","fieldGraph","driftAnalysis","authorizationHistory"):
            assert saved[key]==expected[key],key
    offline = [truth(demo.read(receipt),order,queries[winner]), truth(demo.read(changed["event"]),changed)]
    assert counts == offline
    if "--measure" in sys.argv:
        import json
        def layer(cases):
            return {method:aggregate([case[method] for case in cases]) for method in cases[0]}
        save(dict(graph=graph(), signed=dict(events=len(live["events"]),live=layer(counts),offline=layer(offline),
             receiptAncestors=counts[0]["Semantic"][0],refusalAncestors=counts[1]["Semantic"][0]),
             drift=json.loads((target/"drift.json").read_text()),
             latencyMs=timed(lambda:demo.read(receipt)), queryCount=6))
    if "--browser" in sys.argv:
        fixture_browser(s,demo.browser,demo.task,receipt,"evidence")
    assert s.schema.startswith("isolated_") and s.schema[9:].isalnum()
    for table, field, where, bad in [
        ("evidence_messages","raw_body","kind='context-observation'","decode('ff','hex')"),
        ("execution_events","input_summary","event_type='VERDICT'", """input_summary #- '{decision,policy,rules,0}'""")]:
        def change(sql):
            subprocess.run(test_psql()+["-c",f"SET search_path TO {s.schema};"+sql],check=True)
        change(f"CREATE TABLE original AS SELECT * FROM {table} WHERE {where}; UPDATE {table} SET {field}={bad} WHERE {where}")
        demo.read(receipt,422)
        key = "id" if table=="execution_events" else "event_id"
        change(f"UPDATE {table} t SET {field}=o.{field} FROM original o WHERE o.{key}=t.{key}; DROP TABLE original")
    print("Public-key rebuild and rejection of invalid originals passed")


if __name__=="__main__":
    with running(setup=setup) as stack:
        exercise(stack)
