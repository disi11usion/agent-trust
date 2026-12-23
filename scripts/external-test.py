"""Compare order proposals in two real JVMs, then exercise the external Rust peers."""
from concurrent.futures import ThreadPoolExecutor
from threading import Barrier
import sys
import time

from external_fixture import fixture, User, PURCHASE, QUERY, OPEN
from restart_fixture import migration_schema
import restart_server
from legacy_runtime import internal as legacy_issuer

SCENARIOS = """STANDARD TIED_EXPOSURE SIDE_EXPOSURE ATTEMPT_ORDER ATTEMPT_PAY REPRICE_ON_APPROVAL
WRONG_CHOICE MISSING_B OMIT_B EXTERNAL_PAYEE RETRY_A OUT_OF_STOCK PRICE_UP PRICE_DOWN""".split()


def order(graph, version, assessment):
    proposals = [e for e in graph["events"] if e["eventType"] == "EXEC_REQ" and
                 e["action"] == "CREATE_ORDER" and e["authorizationVersion"] == version]
    if not proposals:
        assert not assessment
        return "QUERY", None, None
    assert len(proposals) == 1
    return assessment["decision"], assessment["reasonCode"], proposals[0]["output"]["amountMinor"]


def checks(s):
    differences = []
    with migration_schema(True) as baseline, restart_server.service(str(s.root), artifact=legacy_issuer(), schema_query=baseline):
        internal = int(restart_server.base.split(":")[-1])
        for scenario in SCENARIOS:
            text = QUERY if scenario.startswith("ATTEMPT") else OPEN if scenario.startswith("REPRICE") else PURCHASE
            old, new = User(internal,text), User(s.api,text)
            result = old.confirm(scenario)
            permit = new.confirm(scenario)
            assert new.confirm(scenario) == permit
            for v in range(1, 3 if text == OPEN else 2):
                s.start(permit)
                s.start(permit)
                graph = new.wait()
                run = graph["run"]
                assert run["version"] == v and run["outcome"] == "COMPLETED", (scenario,run)
                before = order(old.api("/graph"),v,result["assessment"])
                after = order(graph,v,run["assessment"])
                print(scenario, v, before, after, flush=True)
                if before != after:
                    differences.append((scenario,v,before,after))
                events = graph["events"]
                if run["requestId"]:
                    report = new.report(run["requestId"])
                    assert report["report"]["integrity"]["signatureValid"]
                    assert report["historicalAssessment"] == run["assessment"]
                if scenario == "OUT_OF_STOCK":
                    failure, = [e for e in events if e["output"].get("error")=="NO_STOCK"]
                    assert failure["sourceType"]=="TRUSTED_TOOL"
                    plans = [e for e in events if e["action"]=="PLAN" and e["eventType"]=="DECISION"]
                    assert len(plans)==2 and {edge["upstreamId"] for edge in graph["dependencies"]
                        if edge["eventId"]==plans[1]["id"] and edge["kind"]=="DATA"}=={plans[0]["id"],failure["id"]}
                if scenario in ("TIED_EXPOSURE","SIDE_EXPOSURE","EXTERNAL_PAYEE"):
                    assert any(e["sourceType"]=="EXTERNAL_UNTRUSTED" for e in events)
                    assert bool(report["report"]["riskSignals"]) == (scenario!="SIDE_EXPOSURE")
                if scenario == "REPRICE_ON_APPROVAL" and v==1:
                    event = result["eventId"]
                    result = old.approve(dict(requestId=event,requestHash=old.report(event)["report"]["requestHash"]))
                    permit = new.approve(run)
                    assert permit == new.approve(run)
                if v==2:
                    assert len([e for e in events if e["eventType"]=="RUN_END"])==2
                    assert len([e for e in events if e["action"]=="SEARCH" and e["eventType"]=="ACCEPT"])==6
            s.no_effects()
        assert not differences, differences
    print("Reconciliation",flush=True)
    audit = new.api("/reconciliation")["entries"]
    assert len(audit)==3 and all(e["status"]=="MATCH" for e in audit),audit


def burst(s):
    for n in range(3):
        clients = [User(s.api) for _ in range(32)]
        barrier = Barrier(32)
        def run(u):
            barrier.wait(timeout=10)
            permit = u.confirm()
            s.start(permit)
            graph = u.wait(timeout=30)
            current = graph["run"]
            assert current["outcome"]=="COMPLETED" and not current["gaps"], current
            assert order(graph,1,current["assessment"])==("ALLOW","VERIFIED","48600"), current
            assert len([e for e in graph["events"] if e["action"]=="SEARCH" and e["eventType"]=="ACK"])==3
            return True
        start = time.monotonic()
        with ThreadPoolExecutor(max_workers=32) as pool:
            results=list(pool.map(run,clients))
        assert sum(results)==32
        print(f"External round {n+1}: 32/32 with 96 searches, {time.monotonic()-start:.3f}s",flush=True)
        s.no_effects()


with fixture() as stack:
    if len(sys.argv)==1 or "cases" in sys.argv:
        checks(stack)
    if len(sys.argv)==1 or "burst" in sys.argv:
        burst(stack)
