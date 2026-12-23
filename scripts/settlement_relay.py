"""Control delivery between a real merchant and the loopback intake. Never expose a server off host."""
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Thread

from settlement_support import CONCLUSIONS, EXECUTIONS, post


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
