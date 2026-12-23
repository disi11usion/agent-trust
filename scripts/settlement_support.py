"""Loopback EVID-58 checks with fixture-generated keys, real agents and a real ledger."""
from base64 import b64decode, b64encode
from functools import lru_cache
from hashlib import sha256
from http.client import HTTPConnection
import json
import subprocess
import tempfile
import time
from uuid import UUID, uuid4

from external_fixture import User, exchange
from search_fixture import sign


CONCLUSIONS = "/v1/evidence/conclusions"
EXECUTIONS = "/v1/evidence/executions"
MERCHANT = "/v1/execute"


def post(port, path, payload):
    connection = HTTPConnection("127.0.0.1", port, timeout=15)
    try:
        raw = payload if isinstance(payload, bytes) else json.dumps(payload).encode()
        connection.request("POST", path, raw, {"Content-Type": "application/json"})
        with connection.getresponse() as response:
            return response.status, response.read()
    finally:
        connection.close()


def merchant_api(port):
    status, _ = post(port, MERCHANT, {})
    assert status == 400, ("Expected rejection of malformed execution call", status)


def digest(raw):
    return sha256(raw).hexdigest()


@lru_cache(maxsize=256)
def verified(folder, kind, raw):
    envelope = json.loads(raw)
    public = folder / "platform.pub"
    assert digest(public.read_bytes()) == envelope["keyId"]
    payload = b64decode(envelope["payload"], validate=True)
    with tempfile.NamedTemporaryFile() as data, tempfile.NamedTemporaryFile() as signature:
        data.write(f"AgentTrust/{kind}/v1\n".encode() + payload)
        signature.write(b64decode(envelope["signature"], validate=True))
        data.flush()
        signature.flush()
        subprocess.run(["openssl", "pkeyutl", "-verify", "-rawin", "-pubin", "-inkey", public,
                        "-in", data.name, "-sigfile", signature.name], stdout=subprocess.DEVNULL, check=True)
    return json.loads(payload)


def eventually(probe, description, timeout=15):
    until = time.monotonic() + timeout
    while True:
        if probe():
            return
        if time.monotonic() > until:
            raise TimeoutError(description)
        time.sleep(.06)


class Payment:
    def __init__(self, s):
        self.s, self.user = s, User(s.api)
        s.start(self.user.confirm())
        graph = self.user.wait()
        assert graph["events"][0]["output"]["intakeVersion"] == "58"
        assert graph["run"]["outcome"] == "COMPLETED", graph["run"]
        self.target = graph["run"]["paymentRequestId"]
        assert self.target and graph["run"]["paymentAssessment"]["decision"] == "ALLOW"
        self.renew()
        assert self.issue() == self.permit
        self.check_ledger(0)

    def issue(self):
        raw = exchange(self.s.api, f"/api/events/{self.target}/execute", {}, self.user.browser)
        return json.loads(raw)

    def renew(self):
        self.permit = self.issue()
        self.grant = verified(self.s.root, "mandate", b64decode(self.permit["mandate"]))
        assert self.grant["target"] == self.target and self.grant["purpose"] == "PAYMENT"
        assert self.grant["intakeVersion"] == 58

    def send(self, path, kind, **fields):
        raw = sign(self.s.root / "Orchestrator", dict(taskId=self.user.id, **fields), kind)
        return exchange(self.s.evidence, "/v1/evidence/" + path, raw)

    def register(self, **changes):
        params = [dict(self.grant["parameters"], **changes)]
        ticket = self.send("calls", "call-intent", attemptId=str(uuid4()), callee="Merchant",
                           action="EXEC_PAY", parameters=params, upstream=[self.target],
                           retryOf=None, mandate=self.permit["mandate"])
        return dict(ticket=b64encode(ticket).decode(), parameters=params)

    def end(self):
        self.send("runs/end", "run-end", authorizationId=self.grant["authorizationId"],
                  mandateId=self.grant["mandateId"], status="COMPLETED", reason="")

    def execute(self, call):
        return json.loads(exchange(self.s.merchant.port, MERCHANT, call))

    def graph(self):
        return self.user.api("/graph")

    def status(self):
        run = self.graph()["run"]
        payment, = [p for p in run["executions"] if p["requestId"] == self.target]
        return payment

    def check_ledger(self, expected):
        matching = []
        for row in self.s.ledger.read_bytes().splitlines():
            execution = b64decode(json.loads(row)["execution"])
            if verified(self.s.root / "merchant", "execution-receipt", execution)["taskId"] == self.user.id:
                matching.append(execution)
        assert len(matching) == 1 + expected, (self.user.id, len(matching), expected)
        order = verified(self.s.root / "merchant", "execution-receipt", matching[0])
        assert order["executionId"] == self.grant["parameters"]["orderId"]
        if expected:
            payment = verified(self.s.root / "merchant", "execution-receipt", matching[1])
            assert payment["requestId"] == self.target and payment["parameters"] == self.grant["parameters"]
            return matching[1]

    def count(self, table):
        assert table in ("settlement_executions", "settlement_conclusions")
        assert self.target == str(UUID(self.target))
        return int(self.s.sql(f"SELECT count(*) FROM {table} WHERE request_id='{self.target}'"))

    def committed(self, *, revoked=False):
        eventually(lambda: self.count("settlement_executions") == 1, "receipt never arrived")
        raw = self.check_ledger(1)
        execution = verified(self.s.root / "merchant", "execution-receipt", raw)
        state = self.status()
        assert state["state"] == "EXECUTED" and state["afterRevocation"] is revoked, state
        assert state["executionId"] == execution["executionId"]
        payment, = [e for e in self.graph()["events"] if e["eventType"] == "EXEC_RESULT" and e["action"] == "PAY"]
        assert payment["output"]["paymentId"] == execution["executionId"]
        assert payment["input"]["afterRevocation"] == str(revoked).lower()
        assert self.user.report(self.target)["report"]["integrity"]["signatureValid"]
        audit = self.user.api("/reconciliation")["entries"]
        assert len(audit) == 5 and all(e["status"] == "MATCH" for e in audit), audit
        self.s.no_effects()
        return raw


def proposal_evidence(user, graph, scenario):
    """Retain the EVID-57 evidence checks before a separate payment run starts."""
    events = graph["events"]
    if scenario == "OUT_OF_STOCK":
        failure, = [e for e in events if e["output"].get("error") == "NO_STOCK"]
        assert failure["sourceType"] == "TRUSTED_TOOL"
        first, second = [e for e in events if e["action"] == "PLAN" and e["eventType"] == "DECISION"]
        assert {edge["upstreamId"] for edge in graph["dependencies"]
                if edge["eventId"] == second["id"] and edge["kind"] == "DATA"} == {first["id"], failure["id"]}
    if scenario in ("TIED_EXPOSURE", "SIDE_EXPOSURE", "EXTERNAL_PAYEE"):
        assert any(e["sourceType"] == "EXTERNAL_UNTRUSTED" for e in events)
        report = user.report(graph["run"]["requestId"])
        assert bool(report["report"]["riskSignals"]) == (scenario == "TIED_EXPOSURE")
        if scenario == "EXTERNAL_PAYEE":
            payment = user.report(graph["run"]["paymentRequestId"])
            assert any(signal["level"] == "VIOLATION" and "payee" in signal["affectedFields"]
                       for signal in payment["report"]["riskSignals"])
    if graph["run"]["version"] == 2:
        assert sum(e["eventType"] == "RUN_END" for e in events) == 2
        assert sum(e["action"] == "SEARCH" and e["eventType"] == "ACCEPT" for e in events) == 6


def await_payment_receipt(user, graph, target):
    """An ended run cannot change its declaration. Wait only for the same payment's signed result."""
    deadline = time.monotonic() + 15
    mandate = graph["run"]["mandateId"]
    while True:
        run = graph["run"]
        assert graph["integrity"]["trusted"] and run["mandateId"] == mandate
        assert run["purpose"] == "PAYMENT" and run["paymentRequestId"] == target
        assert (run["state"], run["outcome"], run["reason"]) == ("ENDED", "FAILED", "RECEIPT_PENDING")
        payment, = [e for e in run["executions"] if e["requestId"] == target]
        assert not payment["afterRevocation"]
        if payment["state"] == "EXECUTED":
            assert not run["gaps"]
            return graph
        assert payment["state"] == "AWAITING_RECEIPT"
        if time.monotonic() >= deadline:
            raise TimeoutError("Payment receipt never reconciled")
        time.sleep(.25)
        graph = user.api("/graph")
