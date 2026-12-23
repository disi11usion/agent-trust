"""Halt the test JVM after an order commits, while the signed payment proposal is in flight."""
from legacy_runtime import use_dispatch_fixture
merchant_binary = use_dispatch_fixture()

from concurrent.futures import ThreadPoolExecutor
from contextlib import ExitStack
from http.server import ThreadingHTTPServer
from pathlib import Path
from threading import Event, Thread
import os
import signal
import subprocess
import tempfile
import time

from merchant_fixture import Merchant
from restart_fixture import migration_schema
from legacy_runtime import backend, request, service
from role_fixture import launch, ROLES
from search_fixture import Relay, agents, ports, stop


def counts(query, path):
    schema = query.removeprefix("?currentSchema=")
    assert schema.startswith("legacy_") and schema[7:].isalnum()
    return subprocess.check_output([
        "psql", "-X", "-Atq", "-v", "ON_ERROR_STOP=1", "-h", str(Path("../.local").resolve()),
        "-p", os.getenv("AGENT_TRUST_DB_PORT", "55432"), "-U", "agent_trust", "-d", "agent_trust_test",
        "-v", "schema=" + schema, "-v", "task=" + path.split("/")[-1]],
        input="""SET search_path TO :"schema";
        BEGIN;
        SELECT status FROM tasks WHERE id=:'task' FOR UPDATE NOWAIT;
        SELECT (SELECT count(*) FROM orders WHERE task_id=:'task'),
               (SELECT count(*) FROM mock_payments WHERE task_id=:'task'),
               (SELECT count(*) FROM policy_decisions WHERE task_id=:'task'),
               (SELECT count(*) FROM tool_dispatches WHERE task_id=:'task' AND status='PENDING');
        ROLLBACK;""", text=True).strip().splitlines()


os.chdir(backend)
with migration_schema(True) as query, tempfile.TemporaryDirectory() as temp:
    root, port = Path(temp), ports()
    settings = dict(schema_query=query, search_keys=root / "pins", search_port=port)
    body = dict(version=1, inputs="STANDARD")
    with agents(root, port) as (processes, _), Merchant(root, port + 4, executable=merchant_binary), ExitStack() as stack:
        # Relay only the payment proposal. The original process identity and key stay unchanged.
        stop(processes["PaymentAgent"])
        launch(stack, root, port+6, processes, "PaymentAgent")
        payment = port + 5 + ROLES.index("PaymentAgent")
        relay = stack.enter_context(ThreadingHTTPServer(("127.0.0.1", payment), Relay))
        relay.mode, relay.upstream, relay.lookups = "pause", payment+6, 0
        relay.ready, relay.release = Event(), Event()
        Thread(target=relay.serve_forever, daemon=True).start()
        stack.callback(relay.shutdown)
        stack.callback(relay.release.set)
        with service(temp, **settings) as pid:
            task = request("/api/tasks", {"originalRequest": "比较两家商户，购买最低价的同款机械键盘，预算500元"})
            path = "/api/tasks/" + task["task"]["id"]
            with ThreadPoolExecutor(1) as pool:
                job = pool.submit(request, path+"/confirm", body)
                assert relay.ready.wait(5)
                assert counts(query, path) == ["AUTHORIZED", "1|0|1|1"]
                graph = request(path+"/graph")
                assert graph["events"][-1]["agentId"] == "PaymentAgent"
                assert graph["events"][-1]["eventType"] == "ACCEPT"
                assert graph["decisions"][0]["decision"] == "ALLOW"
                os.kill(pid, signal.SIGKILL)
                relay.release.set()
                assert job.exception(timeout=5) is not None
        relay.mode = ""
        with service(temp, **settings):
            # Wait out the original database lease without changing any coordination state.
            time.sleep(12)
            result = request(path+"/recover", body)
            assert result["paymentRequestId"] and relay.lookups == 1
            assert counts(query, path) == ["RUNNING", "1|0|1|0"]
            assert request(path+"/confirm", body) == dict(result, replay=True)
            later = request(path+"/graph")
            assert later["events"][:-1] == graph["events"] and later["events"][-1]["eventType"] == "EXEC_REQ"
            assert later["decisions"] == graph["decisions"]
            assert counts(query, path) == ["RUNNING", "1|0|1|0"]
            print("After JVM halt: original proposal recovered, 1 order, 1 decision, 0 automatic payments")
            execute = "/api/events/" + result["paymentRequestId"] + "/execute"
            receipt = request(execute, {})
            assert receipt["assessment"]["decision"] == "ALLOW" and receipt["receipt"]
            assert request(execute, {}) == dict(receipt, replay=True)
            assert counts(query, path) == ["COMPLETED", "1|1|2|0"]
            print("After explicit execution and replay: 1 order, 1 payment, 2 decisions")
