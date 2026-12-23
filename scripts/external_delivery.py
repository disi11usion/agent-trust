"""Drop replies only after the real search agent has obtained its signed receipt."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import threading
import time

from external_fixture import User, exchange, stop


def lost_response(s):
    name = "SearchAgent-A"
    stop(s.peers[name])
    upstream = s.base + 13
    s.launch(name, {"AGENT_PORT": str(upstream)})

    class Drop(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_POST(self):
            raw = self.rfile.read(int(self.headers["Content-Length"]))
            answer = exchange(upstream, self.path, raw)
            assert json.loads(answer)["receipt"]
            seen.append((raw, answer))
            if len(seen) == 1 or mode == "continuous":
                if mode == "timeout":
                    # A client that consumes the whole two-second ticket cannot recover this result.
                    time.sleep(2.1)
                self.close_connection = True
                return
            self.send_response(200)
            self.send_header("Content-Length", str(len(answer)))
            self.end_headers()
            self.wfile.write(answer)

    with ThreadingHTTPServer(("127.0.0.1", s.base), Drop) as server:
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            for mode in ("once", "timeout", "continuous"):
                seen = []
                u = User(s.api)
                s.start(u.confirm())
                graph = u.wait()
                run = graph["run"]
                assert len(seen) == 2 and seen[0] == seen[1], (mode, len(seen), run)
                calls = [e for e in graph["events"] if e["agentId"] == name]
                first, = [e for e in calls if e["eventType"] in ("ACCEPT", "RETRY")]
                assert sum(e["eventType"] == "RETURN" for e in calls) == 1
                attempt = first["attemptId"]
                row, = [r for r in u.api("/reconciliation")["entries"] if r["attemptId"] == attempt]
                assert row["status"] == "MATCH" and row["merchantCount"] == 1, row
                ack = [e for e in graph["events"] if e["eventType"] == "ACK" and e["attemptId"] == attempt]
                if mode == "continuous":
                    assert run["outcome"] == "FAILED" and not ack, run
                    assert run["callStates"][attempt] == "UNCONFIRMED"
                    assert "UNCONFIRMED:" + attempt in run["gaps"]
                else:
                    assert run["outcome"] == "COMPLETED" and len(ack) == 1 and not run["gaps"], run
                    review = u.report(run["requestId"])
                    assert review["report"]["reconstructionStatus"] == "COMPLETE"
                    assert review["historicalAssessment"]["decision"] == "ALLOW"
                print(mode, run["callStates"][attempt], "one attempt, one result, one merchant quote", flush=True)
                s.no_effects()
        finally:
            server.shutdown()
    stop(s.peers[name])
    s.launch(name)
