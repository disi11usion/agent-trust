"""Process failures, delivery loss, cancellation and interrupted runs, with no database-side fault injection."""
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import signal
import threading
import time

from external_fixture import fixture, User, exchange, stop, ROLES


def idle(s):
    metrics = json.loads(exchange(s.api, "/actuator/metrics/hikaricp.connections.active"))
    assert sum(x["value"] for x in metrics["measurements"]) == 0, metrics


def wait_start(u):
    for _ in range(80):
        g = u.api("/graph")
        if any(e["eventType"]=="ACCEPT" for e in g["events"]):
            return g["events"]
        time.sleep(.03)
    raise AssertionError("Missing accepted plan")


def stopped(s):
    for name in ROLES:
        if name == "Orchestrator":
            continue
        stop(s.peers[name])
        user = User(s.api)
        s.start(user.confirm())
        graph = user.wait()
        run = graph["run"]
        assert run["outcome"]=="FAILED" and run["gaps"] and not run["requestId"], run
        calls = [e for e in graph["events"] if e["agentId"]==name and e["eventType"] in ("ACCEPT","RETRY")]
        assert len(calls)==(2 if name.startswith("Search") else 1), calls
        assert all(run["callStates"][e["attemptId"]] in ("UNKNOWN","PENDING") for e in calls)
        assert all(e["eventType"]!="ACK" or e["attemptId"] not in {c["attemptId"] for c in calls} for e in graph["events"])
        s.no_effects()
        print(name, run["reason"], "attempts", len(calls), flush=True)
        s.launch(name)
    stop(s.merchant.process)
    u=User(s.api)
    s.start(u.confirm())
    g=u.wait()
    assert g["run"]["outcome"]=="FAILED" and not g["run"]["requestId"]
    assert len([e for e in g["events"] if e["eventType"]=="RETRY"])==3
    s.merchant.restart()
    print("Merchant unavailable: three bounded retries, no order",flush=True)


@contextmanager
def paused(proc):
    proc.send_signal(signal.SIGSTOP)
    try:
        yield
    finally:
        proc.send_signal(signal.SIGCONT)


def revoked(s):
    with paused(s.peers["PlannerAgent"]):
        u=User(s.api)
        permit=u.confirm()
        with ThreadPoolExecutor(max_workers=8) as pool:
            list(pool.map(s.start,[permit]*8))
        events=wait_start(u)
        assert len(events)==4
        idle(s)
        u.api("/revoke",{"version":1})
        snapshot=u.wait("REVOKED")["events"]
        assert len(snapshot)==5 and snapshot[-1]["eventType"]=="REVOKE"
    time.sleep(.5)
    assert u.api("/graph")["events"]==snapshot
    assert s.sql("SELECT count(*) FROM evidence_rejections WHERE reason='REVOKED'")!="0"
    print("Duplicate submissions, paused planner, pool idle and REVOKE only",flush=True)


def interrupted(s):
    with paused(s.peers["PlannerAgent"]):
        u=User(s.api)
        permit=u.confirm()
        s.start(permit)
        original=wait_start(u)
        s.peers["Orchestrator"].kill()
        s.peers["Orchestrator"].wait(timeout=5)
        s.launch("Orchestrator")
        s.start(permit)
    time.sleep(.4)
    snapshot=u.api("/graph")["events"]
    assert snapshot[:len(original)]==original and len(snapshot)<=len(original)+1
    assert not any(e["eventType"] in ("ACK","RUN_END") for e in snapshot)
    print("Killed orchestrator, restarted with original claim marker",flush=True)
    return u,snapshot


def lost_response(s):
    name="SearchAgent-A"
    stop(s.peers[name])
    upstream=s.base+13
    s.launch(name,{"AGENT_PORT":str(upstream)})
    seen=[]
    class Drop(BaseHTTPRequestHandler):
        def log_message(self,*args):
            pass
        def do_POST(self):
            raw=self.rfile.read(int(self.headers["Content-Length"]))
            answer=exchange(upstream,self.path,raw)
            assert json.loads(answer)["receipt"]
            seen.append(True)
            self.close_connection=True

    with ThreadingHTTPServer(("127.0.0.1",s.base),Drop) as server:
        threading.Thread(target=server.serve_forever,daemon=True).start()
        try:
            u=User(s.api)
            s.start(u.confirm())
            g=u.wait()
            assert seen==[True] and g["run"]["outcome"]=="FAILED",g["run"]
            first,=[e for e in g["events"] if e["eventType"]=="ACCEPT" and e["agentId"]==name]
            assert g["run"]["callStates"][first["attemptId"]]=="UNCONFIRMED"
            assert not any(e["eventType"]=="ACK" and e["attemptId"]==first["attemptId"] for e in g["events"])
            print("Lost signed response: UNCONFIRMED, no fake ACK",flush=True)
        finally:
            server.shutdown()
    stop(s.peers[name])
    s.launch(name)


with fixture() as stack:
    pending, before=interrupted(stack)
    revoked(stack)
    lost_response(stack)
    stopped(stack)
    u=User(stack.api)
    stack.start(u.confirm())
    assert u.wait()["run"]["outcome"]=="COMPLETED"
    with ThreadPoolExecutor(max_workers=1) as pool:
        with paused(stack.merchant.process):
            audit=pool.submit(u.api,"/reconciliation")
            time.sleep(.25)
            assert not audit.done()
            idle(stack)
        assert all(e["status"]=="MATCH" for e in audit.result()["entries"])
        print("Reconciliation awaiting merchant: 0 active connections",flush=True)
    assert pending.wait("INTERRUPTED",70)["events"]==before
    assert pending.api("/graph")["events"]==before
    print("60-second interruption: verified immutable history, no resume",flush=True)
