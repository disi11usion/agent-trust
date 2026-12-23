"""Control delivery between a real merchant and the loopback intake. Never expose a server off host."""
from base64 import b64decode
from contextlib import contextmanager
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Condition, Thread

from settlement_support import CONCLUSIONS, EXECUTIONS, digest, post, verified


@contextmanager
def relay(s, handler):
    errors = []

    class Forward(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_POST(self):
            try:
                assert self.path in (CONCLUSIONS, EXECUTIONS)
                body = self.rfile.read(int(self.headers["Content-Length"]))
                result = handler(self.path, body)
                if result is None:
                    result = post(s.evidence, self.path, body)
                status, answer = result
            except BaseException as error:
                errors.append(error)
                status, answer = 500, b""
            try:
                self.send_response(status)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(answer)))
                self.end_headers()
                self.wfile.write(answer)
            except ConnectionError:
                pass  # Intentional timeout or process exit.

    with ThreadingHTTPServer(("127.0.0.1", 0), Forward) as server:
        thread = Thread(target=server.serve_forever, args=(.025,), daemon=True)
        thread.start()
        try:
            s.merchant.restart(evidence=server.server_port)
            yield
        finally:
            server.shutdown()
            thread.join()
            if errors:
                raise errors[0]
            s.merchant.restart()


@contextmanager
def after_replay(s, handler):
    """Arm a platform crash only after the restarted merchant's existing receipts are acknowledged."""
    prior = {b64decode(json.loads(line)["execution"], validate=True) for line in s.ledger.read_bytes().splitlines()}
    pending = set(prior)
    ready = Condition()

    def forward(path, raw):
        if path != EXECUTIONS or raw not in prior:
            return handler(path, raw)
        receipt = verified(s.root / "merchant", "execution-receipt", raw)
        status, answer = post(s.evidence, path, raw)
        assert status == 200, status
        ack = verified(s.root, "execution-ack", answer)
        assert ack["receiptDigest"] == digest(raw)
        assert all(ack[key] == receipt[key] for key in ("taskId", "requestId", "executionId"))
        with ready:
            pending.discard(raw)
            ready.notify_all()
        return status, answer

    with relay(s, forward):
        with ready:
            assert ready.wait_for(lambda: not pending, timeout=15), f"Missing {len(pending)} startup acknowledgements"
        yield
