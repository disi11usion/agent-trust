"""Local-only signed calls. The mock executor consumes the exact ticket and conclusion."""
from base64 import b64decode, b64encode
import json
import subprocess
from time import time

from scripts.integration.unknown_task import install_contracts, uid
from scripts.integration.wire60 import client, digest, exchange, handoff, sign, verified


def now():
    return int(time()*1000)


def setup(stack):
    simple = dict(type="integer", origin="generated")
    action = dict(name="QUOTE", kind="query", output=dict(value=simple))
    selection = dict(name="ORDER", kind="propose", accepts=[dict(action="QUOTE", many=True)],
                     output=dict(value=dict(type="integer", origin="selected", **{"from": ["QUOTE.value"]})))
    actions = dict(Intake=dict(name="DESCRIBE", kind="declare"),
                   **{name: action for name in ("Team", "Left", "Right", "A", "B", "C", "Runtime")},
                   Buyer=selection, Strict=selection,
                   Sink=dict(name="APPLY", kind="execute", executes="ORDER", accepts=[dict(action="ORDER")],
                             output=dict(value=dict(type="integer", origin="copied", **{"from":["ORDER.value"]}),
                                         executionId=dict(type="uuid", origin="generated"))))
    policies = {name: dict(inputEvidence=dict(observer="Runtime", requireReceived=name=="Strict",
                                              requireObserved=name=="Strict")) for name in actions if name!="Runtime"}
    install_contracts(stack, actions, policies)


def scope(limit):
    return dict(actions=["ORDER"], limits={"ORDER.value":{"max":limit}}, reconfirm=[], maxExecutions={"ORDER":1})


class Scenario:
    def __init__(self, s):
        self.s, self.browser = s, client()
        self.attempts, self.orders, self.nonces = {}, {}, {}
        issued = now()
        for name, contract in s.contracts.items():
            self.post(name, "agent-manifest", "manifests", dict(agentId=name, contract=contract,
                      manifestVersion=1, protocolVersions=[60], issuedAt=issued, expiresAt=issued+600000))
        text = "并行询价，选择一份报价，至多执行一次"
        first = json.loads(exchange(s.api, "/api/tasks", dict(originalRequest=text, entryAgent="Intake"), self.browser))
        handoff(s, self.browser)
        self.task = first["taskId"]
        self.path = "/api/tasks/" + self.task
        permit = verified(s.platform, "mandate", b64decode(first["mandate"]))
        _, declaration = self.post("Intake", "task-declaration", "declarations",
            dict(taskId=self.task, mandateId=permit["mandateId"], version=1, supersedes=None,
                 requestDigest=digest(text.encode()), goal=text, plan=["A","B","C","Buyer","Sink"],
                 facts={}, keyFields=["ORDER.value"], requestedGrant=scope(10)))
        run = json.loads(exchange(s.api, self.path+"/confirm",
                         dict(version=1, declarationDigest=digest(declaration)), self.browser))
        raw = b64decode(run["mandate"])
        root = verified(s.platform, "mandate", raw)
        self.auth = dict(taskId=self.task, authorizationId=root["authorizationId"], authorizationVersion=1)
        self.root = ("Orchestrator", root["mandateId"], raw, root["expiresAt"])

    def post(self, actor, kind, path, body, status=200):
        raw = sign(self.s.identities / actor, body, kind)
        return exchange(self.s.evidence, "/v1/evidence/"+path, raw, expected=status), raw

    def read(self, event, status=200):
        raw = exchange(self.s.base+18, f"/trace-api/events/{event}/trace-report", browser=self.browser, expected=status)
        assert b"platform.pk8" not in raw and b"contextDigest" not in raw
        return json.loads(raw)

    def delegate(self, parent, actor, depth, limit, status=200, **changes):
        caller, ident, credential, expiry = parent
        resources = ["A.QUOTE","B.QUOTE","C.QUOTE","Buyer.ORDER","Sink.APPLY","Strict.ORDER"]
        if depth == 0 and actor=="Right":
            resources.remove("Strict.ORDER")
        data = self.auth | dict(delegationId=uid(), delegatee=actor, parentId=ident, parentDigest=digest(credential),
                                resources=resources, grant=scope(limit), expiresAt=expiry-250,
                                remainingDepth=depth, canRedelegate=depth>0) | changes
        raw, _ = self.post(caller, "delegation-request", "delegations", data, status)
        if status==200:
            grant = verified(self.s.platform, "delegation-credential", raw)
            assert grant["audience"]==actor and grant["terms"]==data
            return actor, data["delegationId"], raw, grant["expiresAt"]

    def peer(self, actor, stage, payload):
        root = self.s.root
        return subprocess.check_output([root/"mock-agents/target/release/examples/evidence_peer",
             self.s.platform/"platform.pub", self.s.identities/actor/"platform.pk8", stage,
             self.s.state if stage=="apply" else actor], input=json.dumps(payload).encode())

    def observe(self, actor, ticket, inputs, stage, coverage="FULL", status=200):
        s = self.s
        payload = dict(ticket=b64encode(ticket).decode(), message=uid(), inputs=inputs, coverage=coverage)
        raw = self.peer(actor, stage, payload)
        path = "/v1/evidence/" + ("inputs" if stage=="receive" else "observations")
        exchange(s.evidence, path, raw, expected=status)
        if status==200 and inputs:
            exchange(s.evidence, path, raw)

    def call(self, parent, actor, inputs=(), mode="FULL", value="2", ack=True):
        caller, _, credential, _ = parent
        action = "APPLY" if actor=="Sink" else "ORDER" if actor in ("Buyer","Strict") else "QUOTE"
        attempt = uid()
        intent = dict(taskId=self.task, attemptId=attempt, action=action, callee=actor, parameters={},
                      inputs=inputs, retryOf=None, mandate=b64encode(credential).decode())
        ticket = exchange(self.s.evidence, "/v1/evidence/calls", self.peer(caller, "register", intent))
        t = verified(self.s.platform, "call-ticket", ticket)
        assert t["caller"]==caller and t["callee"]==actor and t["attemptId"]==attempt
        common = dict(taskId=self.task, attemptId=attempt, ticketDigest=digest(ticket))
        if mode=="bad-actor":
            self.observe(actor, ticket, inputs, "context", status=403)
        if mode!="silent":
            rows = [dict(event=x["event"],fields={"value":"5"}) for x in inputs] if mode=="different" else inputs
            self.observe(actor, ticket, rows, "receive")
        if mode!="receipt-only":
            coverage = mode if mode in ("PARTIAL","OUT_OF_SCOPE","UNAVAILABLE") else "FULL"
            rows = inputs if coverage=="FULL" and mode!="exclude" else []
            self.observe("Runtime", ticket, rows, "context", coverage)
        if actor=="Sink":
            self.orders[attempt] = dict(ticket=b64encode(ticket).decode(), parameters=inputs[0]["fields"])
            return common | dict(requestDigest=t["requestDigest"], requestId=inputs[0]["event"])
        used = [x["event"] for x in inputs[:2]] if action=="ORDER" else []
        result = common | dict(used=used, selected=used[0] if used else None, content=dict(value=value),
                               completedAt=now(), witness=None)
        receipt, raw = self.post(actor, "agent-result", "results", result)
        event = verified(self.s.platform, "result-receipt", receipt)["eventId"]
        self.attempts[event] = attempt
        def confirm():
            return self.post(caller, "call-ack", "acks", common | dict(resultDigest=digest(raw)))
        if ack:
            confirm()
        else:
            self.confirm = confirm
        return dict(event=event, fields=result["content"])

    def query(self, request):
        nonce = uid()
        raw, _ = self.post("Sink", "conclusion-request", "conclusions", request | dict(nonce=nonce))
        self.nonces[digest(raw)] = nonce
        verdict = verified(self.s.platform, "conclusion", raw)
        assert all(verdict[k]==v for k,v in request.items())
        return verdict, raw

    def settle(self, request, raw):
        data = self.orders[request["attemptId"]] | dict(nonce=self.nonces[digest(raw)], execution=uid(),
                                                   conclusion=b64encode(raw).decode())
        wire = self.peer("Sink", "apply", data)
        ack = exchange(self.s.evidence, "/v1/evidence/executions", wire)
        assert exchange(self.s.evidence, "/v1/evidence/executions", wire)==ack
        assert (self.s.state/request["requestId"]).read_bytes()==wire
        return verified(self.s.platform,"execution-ack",ack)["eventId"]
