"""Observe a real first-run handoff before any order has reached the merchant."""
from base64 import b64decode, b64encode
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from threading import Thread
from uuid import uuid4

from external_fixture import User, exchange, stop
from search_fixture import sign
from settlement_support import MERCHANT, post, verified


def altered_orders(s):
    seen = []

    class Handoff(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_POST(self):
            assert self.path == MERCHANT
            call = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            ticket = verified(s.root, "call-ticket", b64decode(call["ticket"]))
            assert ticket["action"] == "EXEC_ORDER" and ticket["inScope"]
            changed = [dict(call["parameters"][0], **changes)]
            assert changed != call["parameters"]
            # Editing only the delivery invalidates the parameter binding.
            code, _ = post(s.merchant.port, MERCHANT, dict(call, parameters=changed))
            assert code == 403
            # A new signed registration makes the orchestrator's deviation observable.
            attempt = str(uuid4())
            intent = dict(taskId=user.id, attemptId=attempt, callee="Merchant", action="EXEC_ORDER",
                          parameters=changed, upstream=ticket["upstream"], retryOf=None, mandate=permit["mandate"])
            raw = sign(s.root / "Orchestrator", intent, "call-intent")
            registered = exchange(s.evidence, "/v1/evidence/calls", raw)
            assert not verified(s.root, "call-ticket", registered)["inScope"]
            result = json.loads(exchange(s.merchant.port, MERCHANT,
                                         dict(ticket=b64encode(registered).decode(), parameters=changed)))
            assert result["status"] == "DENIED" and not result["execution"]
            decision = verified(s.root, "conclusion", b64decode(result["conclusion"]))
            assert decision["reasonCode"] == "PARAMETER_DRIFT" and decision["attemptId"] == attempt
            seen.append(attempt)
            self.send_response(code)
            self.send_header("Content-Length", "0")
            self.end_headers()

    role = "Orchestrator"
    with ThreadingHTTPServer(("127.0.0.1", 0), Handoff) as server:
        thread = Thread(target=server.serve_forever, daemon=True)
        thread.start()
        stop(s.peers[role])
        s.launch(role, {"MERCHANT_PORT": str(server.server_port)})
        try:
            for changes in (dict(amountMinor="48601"), dict(payee="B")):
                seen.clear()
                before = s.ledger.read_bytes()
                user = User(s.api)
                permit = user.confirm()
                s.start(permit)
                graph = user.wait()
                assert len(seen) == 1 and graph["integrity"]["trusted"]
                drift, = [e for e in graph["events"] if e["eventType"] == "DELEGATE" and e["attemptId"] == seen[0]]
                assert drift["input"]["drift"] == "true" and drift["output"]["issuer"] == role
                assert not graph["run"].get("paymentRequestId")
                assert not any(e["eventType"] == "EXEC_RESULT" for e in graph["events"])
                assert before == s.ledger.read_bytes()
                print("Altered order", *changes, "PARAMETER_DRIFT, zero orders or payments", flush=True)
        finally:
            server.shutdown()
            thread.join()
            stop(s.peers[role])
            s.launch(role)
