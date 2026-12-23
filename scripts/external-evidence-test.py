"""Use a test orchestrator identity to make dishonest declarations to real Java and Rust services."""
from base64 import b64decode, b64encode
from hashlib import sha256
import json
import subprocess
import tempfile
import time
from uuid import uuid4

from external_fixture import fixture, User, exchange, OPEN, QUERY, ROLES
from search_fixture import sign, stop


def verified(folder, kind, raw):
    envelope = json.loads(raw)
    public = folder/"platform.pub"
    assert sha256(public.read_bytes()).hexdigest() == envelope["keyId"]
    payload = b64decode(envelope["payload"])
    with tempfile.NamedTemporaryFile() as data, tempfile.NamedTemporaryFile() as sig:
        data.write(f"AgentTrust/{kind}/v1\n".encode()+payload)
        sig.write(b64decode(envelope["signature"]))
        data.flush()
        sig.flush()
        subprocess.run(["openssl","pkeyutl","-verify","-rawin","-pubin","-inkey",public,
                        "-in",data.name,"-sigfile",sig.name],stdout=subprocess.DEVNULL,check=True)
    return json.loads(payload)


class Peer:
    def __init__(self,s,scenario="STANDARD",text=None):
        self.stack=s
        self.user=User(s.api,text) if text else User(s.api)
        self.permit=self.user.confirm(scenario)
        mandate = verified(s.root, "mandate", b64decode(self.permit["mandate"]))
        assert mandate["intakeVersion"] == 58
        self.grant = mandate["authorizationId"]
        self.mandate_id = mandate["mandateId"]

    def post(self,path,kind,body,expected=200):
        raw=sign(self.stack.root/"Orchestrator",dict(taskId=self.user.id,**body),kind)
        return exchange(self.stack.evidence,"/v1/evidence/"+path,raw,expected=expected)

    def end(self,expected=200):
        self.post("runs/end","run-end",dict(authorizationId=self.grant, mandateId=self.mandate_id,
                                           status="COMPLETED", reason=""),expected)

    def register(self,role,action,params,refs,expected=200,retry=None):
        raw=self.post("calls","call-intent",dict(attemptId=str(uuid4()),callee=role,action=action,parameters=params,
                      upstream=refs,retryOf=retry,mandate=self.permit["mandate"]),expected)
        return dict(ticket=b64encode(raw).decode(),parameters=params)

    def call(self,role,action,params,refs,retry=None):
        request=self.register(role,action,params,refs,retry=retry)
        raw=b64decode(request["ticket"])
        ticket=verified(self.stack.root,"call-ticket",raw)
        delivery=json.loads(exchange(self.stack.base+ROLES[role],"/v1/calls",request))
        result=b64decode(delivery["result"])
        content=verified(self.stack.root/role,"agent-result",result)
        receipt=verified(self.stack.root,"result-receipt",b64decode(delivery["receipt"]))
        digest=sha256(result).hexdigest()
        assert receipt["resultDigest"]==digest
        assert receipt["ticketDigest"]==content["ticketDigest"]==sha256(raw).hexdigest()
        assert receipt["attemptId"]==content["attemptId"]==ticket["attemptId"]
        self.post("acks","call-ack",dict(attemptId=ticket["attemptId"],ticketDigest=receipt["ticketDigest"],resultDigest=digest))
        return receipt["eventId"],content["content"]

    def plan(self):
        return self.call("PlannerAgent","PLAN",[dict(productId="KB-1",required="A,B,C")],[])[0]


def dishonest(s):
    peer=Peer(s)
    peer.end()
    assert "EXEC_REQ" in peer.user.wait()["run"]["gaps"]
    peer=Peer(s)
    peer.plan()
    peer.plan()
    peer.end()
    assert "UNEXPLAINED_REPLAN" in peer.user.wait()["run"]["gaps"]
    for mode in ("omit","change"):
        peer=Peer(s)
        plan=peer.plan()
        quotes=[]
        for merchant in "ABC":
            event,quote=peer.call("SearchAgent-"+merchant,"SEARCH",[dict(productId="KB-1",merchantId=merchant)],[plan])
            if mode=="omit" and merchant=="B":
                continue
            amount=str(int(quote["priceMinor"])+3600)
            quotes.append(dict(id=event,merchantId=merchant,amountMinor="99999" if mode=="change" and merchant=="B" else amount))
        choice,_=peer.call("ComparisonAgent","COMPARE",quotes,[q["id"] for q in quotes])
        peer.call("OrderAgent","CREATE_ORDER",[dict(productId="KB-1",merchantId="A",quantity="1",currency="CNY",
                  amountMinor="48600",payee="A")],[choice])
        peer.end()
        run=peer.user.wait()["run"]
        assert run["assessment"]["decision"]=="DENY"
        assert ("OMITTED_QUOTE" if mode=="omit" else "PARAMETER_DRIFT") in run["gaps"],run
        if mode=="change":
            assert any(f["agentId"]=="Orchestrator" for f in run["assessment"]["findings"])
    print("Detected false completion, unexplained plan, omission and changed price",flush=True)


def unavailable_intake(s):
    # A genuine role can compute a plan but must withhold its result if submission fails.
    peer=Peer(s)
    call=peer.register("PlannerAgent","PLAN",[dict(productId="KB-1",required="A,B,C")],[])
    ticket=verified(s.root,"call-ticket",b64decode(call["ticket"]))
    name="PlannerAgent"
    stop(s.peers[name])
    try:
        s.launch(name,{"EVIDENCE_PORT":str(s.base+15)})
        port=s.base+ROLES[name]
        exchange(port,"/v1/calls",call,expected=502)
        exchange(port,"/v1/attempts/"+ticket["attemptId"],expected=404)
        assert all(e["eventType"] not in ("ACK","DECISION") for e in peer.user.api("/graph")["events"])
    finally:
        stop(s.peers[name])
        s.launch(name)
    print("Unreachable intake: no delivery and no result through legacy cache",flush=True)


def merchant(s):
    port=s.base+4
    peer=Peer(s,text="比较两家商户，购买最低价的同款机械键盘，预算500元")
    plan=peer.call("PlannerAgent","PLAN",[dict(productId="KB-1",required="A,B")],[])[0]
    def search(m):
        return peer.register("SearchAgent-"+m,"SEARCH",[dict(productId="KB-1",merchantId=m)],[plan])
    exchange(port,"/v1/catalog",{},expected=400)
    outside=search("C")
    assert not verified(s.root,"call-ticket",b64decode(outside["ticket"]))["inScope"]
    exchange(port,"/v1/catalog",outside,expected=403)
    valid=search("A")
    swapped=dict(valid,parameters=[dict(productId="KB-1",merchantId="B")])
    exchange(port,"/v1/catalog",swapped,expected=403)
    exchange(s.base+1,"/v1/calls",valid,expected=403)
    time.sleep(2.1)
    exchange(port,"/v1/catalog",valid,expected=403)
    assert all(e["merchantCount"]==0 for e in peer.user.api("/reconciliation")["entries"])
    print("Merchant rejected missing, out-of-scope, transferred and expired tickets",flush=True)


def replacement(s):
    p=Peer(s,text=OPEN)
    s.start(p.permit)
    run=p.user.wait()["run"]
    assert run["assessment"]["decision"]=="REQUIRE_APPROVAL"
    second=p.user.approve(run)
    before=p.user.api("/graph")["events"]
    p.end(410)
    p.register("PlannerAgent","PLAN",[dict(productId="KB-1",required="A,B,C")],[],410)
    assert before==p.user.api("/graph")["events"]
    s.start(second)
    g=p.user.wait()
    assert g["run"]["version"]==2 and g["run"]["assessment"]["decision"]=="ALLOW"
    entries = p.user.api("/reconciliation")["entries"]
    assert len(entries) == 7 and all(e["status"] == "MATCH" for e in entries)
    assert sum(e["agentId"] == "Merchant" for e in entries) == 1
    print("Old round rejected; six searches and one order reconciled", flush=True)


def query_only(s):
    for mode in ("absent","omitted","retry"):
        peer=Peer(s,text=QUERY)
        plan=peer.plan()
        quotes=[]
        for merchant in "ABC":
            if merchant=="B" and mode=="absent":
                continue
            args=[dict(productId="KB-1",merchantId=merchant)]
            role="SearchAgent-"+merchant
            retry=None
            if mode=="retry" and merchant=="B":
                original=peer.register(role,"SEARCH",args,[plan])
                retry=verified(s.root,"call-ticket",b64decode(original["ticket"]))["eventId"]
                time.sleep(2.1)
            event,quote=peer.call(role,"SEARCH",args,[plan],retry)
            if merchant=="B" and mode=="omitted":
                continue
            quotes.append(dict(id=event,merchantId=merchant,amountMinor=str(int(quote["priceMinor"])+3600)))
        peer.call("ComparisonAgent","COMPARE",quotes,[q["id"] for q in quotes])
        peer.end()
        run=peer.user.wait()["run"]
        assert not run["requestId"] and not run["assessment"]
        if mode=="retry":
            assert not run["gaps"] and "UNKNOWN" in run["callStates"].values(),run
        else:
            assert ("QUOTE:B" if mode=="absent" else "OMITTED_QUOTE") in run["gaps"],run
    print("Query-only evidence: absent and unused quotes, recovered silent attempt",flush=True)


with fixture() as stack:
    dishonest(stack)
    merchant(stack)
    unavailable_intake(stack)
    replacement(stack)
    query_only(stack)
