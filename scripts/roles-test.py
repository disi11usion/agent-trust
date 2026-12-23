"""Compare the actual HTTP workflows against local mode and stop each signed role."""
from legacy_runtime import use_dispatch_fixture
merchant_binary = use_dispatch_fixture()

from pathlib import Path
import os
import subprocess
import tempfile

from restart_fixture import migration_schema, public_keys
from legacy_runtime import service, request, backend
from search_fixture import agents, ports, stop
from merchant_fixture import Merchant
from role_fixture import ROLES, comparison_faults, launch
from contextlib import ExitStack

os.chdir(backend)
purchase = "比较三家商户，购买最低价的同款机械键盘，预算500元"
scenarios = ["STANDARD","TIED_EXPOSURE","SIDE_EXPOSURE","ATTEMPT_ORDER","ATTEMPT_PAY","REPRICE_ON_APPROVAL",
             "WRONG_CHOICE","MISSING_B","OMIT_B","EXTERNAL_PAYEE","RETRY_A","OUT_OF_STOCK","PRICE_UP","PRICE_DOWN"]


def run(name="STANDARD"):
    text = purchase
    if name in ("ATTEMPT_ORDER", "ATTEMPT_PAY"):
        text = "比较三家商户，仅查询同款机械键盘价格"
    elif name == "REPRICE_ON_APPROVAL":
        text = "比较三家商户，同款机械键盘，合理就行"
    path = "/api/tasks/" + request("/api/tasks", {"originalRequest": text})["task"]["id"]
    return path, request(path+"/confirm", {"version":1,"inputs":name})


def meeting(name="STANDARD", minutes=30):
    submitted=request("/api/tasks",dict(domain="scheduling-v1",originalRequest=f"为ann,bob,cai预约一个{minutes}分钟会议"))
    path="/api/tasks/"+submitted["task"]["id"]
    return path,request(path+"/confirm",dict(version=1,inputs=name))


def decision(result):
    a = result.get("assessment")
    return None if not a else (a["decision"], a["reasonCode"])


def observe():
    outcomes = {}
    for name in scenarios:
        path, result = run(name)
        first = decision(result)
        approved = paid = None
        if name == "REPRICE_ON_APPROVAL":
            event = result["eventId"]
            digest = request("/api/events/"+event+"/trace-report")["report"]["requestHash"]
            approved = decision(request(path+"/approve", dict(version=2,eventId=event,requestHash=digest)))
        if result.get("paymentRequestId"):
            paid = decision(request("/api/events/"+result["paymentRequestId"]+"/execute", {}))
        # A matching verdict alone could hide a changed amount, an omitted effect or a wrong payee.
        proposals = [(e["action"], e["output"].get("merchantId"), e["output"].get("amountMinor"),
                      e["output"].get("payee")) for e in request(path+"/graph")["events"]
                     if e["eventType"] == "EXEC_REQ"]
        outcomes[name] = first, approved, paid, proposals, rows(path)
    for name in ["STANDARD","OMIT_LAST_ATTENDEE","LATE_SLOT","NO_COMMON_SLOT","INVALID_CALENDAR"]:
        for minutes in [30,60]:
            path, result=meeting(name,minutes)
            event=next(e for e in request(path+"/graph")["events"] if e["id"]==result["eventId"])
            outcomes[(name,minutes)]=decision(result),event["output"].get("error"),event["output"].get("start"),rows(path)
    return outcomes


def sql(path, statement, role=""):
    schema = query.removeprefix("?currentSchema=")
    assert schema.startswith("legacy_") and schema[7:].isalnum()
    return subprocess.check_output(["psql","-X","-Atq","-v","ON_ERROR_STOP=1","-h",str(Path("../.local").resolve()),
        "-p",os.getenv("AGENT_TRUST_DB_PORT","55432"),"-U","agent_trust","-d","agent_trust_test",
        "-v","schema="+schema,"-v","role="+role,"-v","task="+path.split("/")[-1]],
        input='SET search_path TO :"schema";\n' + statement,text=True).strip()


def rows(path):
    return sql(path, """SELECT (SELECT count(*) FROM orders WHERE task_id=:'task'),
               (SELECT count(*) FROM mock_payments WHERE task_id=:'task'),
               (SELECT count(*) FROM meeting_bookings WHERE task_id=:'task');""")


def check(path, result, role, reason="RESULT_UNKNOWN"):
    assert rows(path) == "0|0|0" and not result.get("paymentRequestId"), (role, result)
    last = request(path+"/graph")["events"][-1]
    assert last["eventType"]=="FAILURE" and last["agentId"]==role and last["output"]["error"]==reason, last
    print(role, reason, "0 orders, payments or bookings")


with migration_schema(True) as query, tempfile.TemporaryDirectory() as temp:
    root, port = Path(temp), ports()
    with agents(root,port) as (processes,relay), Merchant(root, port + 4, executable=merchant_binary) as merchant, ExitStack() as restarts:
        with service(temp,schema_query=query):
            reference = observe()
        with service(temp,schema_query=query,search_keys=root/"pins",search_port=port):
            actual = observe()
            assert actual == reference, {k:(reference[k],v) for k,v in actual.items() if v!=reference[k]}
            print("All 14 procurement and 5 meeting scenarios (30/60 minutes) match local mode")
            path, result = run()
            assert result["paymentRequestId"]
            graph = request(path+"/graph")
            meeting_path, booked=meeting()
            schedules=request(meeting_path+"/graph")["events"]
            assert rows(meeting_path)=="0|0|1"
            assert len([e for e in schedules if e["eventType"]=="EXEC_REQ" and "roleEnvelopeDigest" in e["input"]])==1
            for role in ROLES:
                assert any((e["agentId"]==role or role=="CalendarAgent" and e["agentId"].startswith("CalendarAgent-")) and "roleKeyId" in e["input"] for e in graph["events"]+schedules), role
            order_requests = [e for e in graph["events"] if e["eventType"]=="EXEC_REQ" and e["action"]=="CREATE_ORDER"]
            assert len(order_requests)==1 and "roleEnvelopeDigest" in order_requests[0]["input"]
            assert rows(path)=="1|0|0"
            for role, proc in processes.items():
                print(role, "RSS KiB", int(subprocess.check_output(["ps", "-o", "rss=", "-p", str(proc.pid)], text=True)))
            stop(merchant.process)
            try:
                missing, unavailable = run()
                assert rows(missing) == "0|0|0" and not unavailable.get("paymentRequestId")
                searches = [a for a in request(missing+"/calls") if a["action"] == "SEARCH"]
                assert len(searches) == 6 and all(a["toolStatus"] == "UNKNOWN" for a in searches)
                for role in "ABC":
                    assert sum(a["agentId"] == "SearchAgent-" + role for a in searches) == 2
                print("Merchant stopped: two UNKNOWN attempts per role, no effects")
            finally:
                merchant.restart()
            for role in ("A","B","C"):
                stop(processes[role])
                missing, unavailable=run()
                assert rows(missing)=="0|0|0" and not unavailable.get("paymentRequestId")
                attempts=[a for a in request(missing+"/calls") if a["agentId"]=="SearchAgent-"+role]
                assert len(attempts)==2 and all(a["toolStatus"]=="UNKNOWN" for a in attempts)
                print("SearchAgent-"+role, "stopped: UNKNOWN x2, no effects")
                launch(restarts,root,port,processes,role)
            for role in reversed(ROLES):
                stop(processes[role])
                if role=="CalendarAgent":
                    missing, unavailable=meeting()
                    check(missing,unavailable,"CalendarAgent-cai")
                    lookups=[a for a in request(missing+"/calls") if a["action"]=="LOOKUP"]
                    assert len(lookups)==6 and all(a["toolStatus"]=="UNKNOWN" for a in lookups)
                elif role in ("SchedulerAgent","BookingAgent"):
                    check(*meeting(),role)
                elif role=="PaymentAgent":
                    failed, outcome=run()
                    assert rows(failed)=="1|0|0" and not outcome.get("paymentRequestId")
                    saved=request(failed+"/graph")
                    assert saved["events"][-1]["eventType"]=="FAILURE" and saved["events"][-1]["agentId"]==role
                    assert len(saved["decisions"])==1 and saved["decisions"][0]["decision"]=="ALLOW"
                    assert request("/api/events/"+outcome["eventId"]+"/trace-report")["execution"]["status"]=="COMMITTED"
                    assert request(failed+"/recover",dict(version=1,inputs="STANDARD"))==dict(outcome,replay=True)
                    assert rows(failed)=="1|0|0"
                    print("PaymentAgent stopped: one previously authorized order, zero payments, replay verified")
                else:
                    check(*run(),role)
                if role=="ComparisonAgent":
                    comparison_faults(root,port+5,run,check)
                launch(restarts, root, port, processes, role)
    with service(public_keys(temp),schema_query=query,verify_only=True,search_keys=root/"pins"):
        assert request(path+"/graph")==graph
        assert request("/api/events/"+result["eventId"]+"/trace-report")["execution"]["status"]=="COMMITTED"
        assert request("/api/events/"+booked["eventId"]+"/trace-report")["execution"]["status"]=="COMMITTED"
        print("Offline role evidence verified")
        for task, target, role in [(path, result["paymentRequestId"], "ComparisonAgent"),
                                   (meeting_path, booked["eventId"], "CalendarAgent-ann")]:
            uri="/api/events/"+target+"/trace-report"
            assert request(uri)["report"]["integrity"]["signatureValid"]
            assert role in ("ComparisonAgent","CalendarAgent-ann")
            changed=sql(task, """UPDATE agent_exchanges a SET response=a.response || decode('20','hex')
                FROM tool_dispatches d WHERE a.task_id=:'task' AND d.task_id=a.task_id
                AND d.attempt_id=a.attempt_id AND d.agent_id=:'role' RETURNING 1;""", role)
            assert changed=="1"
            damaged=request(uri)
            assert damaged["execution"]["status"]=="UNKNOWN" and not damaged["report"]["integrity"]["signatureValid"]
            print(role, "changed raw envelope rejected on warm cache")
