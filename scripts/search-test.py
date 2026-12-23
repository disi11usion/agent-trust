"""Exercise the remote catalog and merchant through the complete signed workflow."""
from legacy_runtime import use_dispatch_fixture
merchant_binary = use_dispatch_fixture()

from concurrent.futures import ThreadPoolExecutor
from functools import partial
from pathlib import Path
import os
import signal
import shutil
import subprocess
import tempfile
import time
import urllib.error

from restart_fixture import migration_schema, public_keys
from legacy_runtime import request, service, backend
from search_fixture import agents, ports, protocol_checks, stop
from merchant_fixture import Merchant, reconcile, merchant_checks

os.chdir(backend)
purchase = "比较三家商户，购买最低价的同款机械键盘，预算500元"
confirm = {"version": 1, "inputs": "STANDARD"}


def create(text=purchase):
    return "/api/tasks/" + request("/api/tasks", {"originalRequest": text})["task"]["id"]


def report(event):
    return request("/api/events/" + event + "/trace-report")


def events(path):
    return request(path + "/graph")["events"]


def run(scenario="STANDARD", text=purchase):
    path = create(text)
    return path, request(path + "/confirm", dict(confirm, inputs=scenario))


def no_order(path):
    assert not any(e["eventType"] == "EXEC_RESULT" for e in events(path))
    assert sql("SELECT (SELECT count(*) FROM orders WHERE task_id=:'task') + "
               "(SELECT count(*) FROM mock_payments WHERE task_id=:'task');", path) == "0"


def sql(statement, path):
    schema = query.removeprefix("?currentSchema=")
    assert schema.startswith("legacy_") and schema[7:].isalnum()
    return subprocess.check_output(["psql", "-X", "-Atq", "-v", "ON_ERROR_STOP=1", "-h", str(Path("../.local").resolve()),
        "-p", os.getenv("AGENT_TRUST_DB_PORT", "55432"), "-U", "agent_trust", "-d", "agent_trust_test",
        "-v", "schema=" + schema, "-v", "task=" + path.split("/")[-1]],
        input='SET search_path TO :"schema";\n' + statement, text=True).strip()


def faults(relay):
    for mode, error in dict(replay="AGENT_BINDING", impostor="AGENT_KEY", domain="AGENT_INVALID", tamper="AGENT_INVALID",
                            expire="AGENT_EXPIRED", price="MERCHANT_CONTENT", digest="AGENT_BINDING",
                            forge="MERCHANT_INVALID", swap="MERCHANT_BINDING", omit="MERCHANT_RECEIPT_MISSING").items():
        relay.mode = mode
        path, result = run()
        assert result["assessment"]["decision"] == "DENY", mode
        no_order(path)
        failures = [e for e in events(path) if e["eventType"] == "FAILURE"]
        assert len(failures) == 1 and failures[0]["output"]["error"] == error, failures
        assert len(failures[0]["input"]["envelopeDigest"]) == 64
        assert sql("SELECT count(response) FROM agent_exchanges JOIN tool_dispatches USING(task_id, attempt_id) WHERE task_id=:'task' AND agent_id LIKE 'SearchAgent-%';", path) == "3"
        assert [r["agentId"] for r in reconcile(path) if r["status"] == "CONTENT_MISMATCH"] == ["SearchAgent-B"]
        print("Rejected", mode, error)
    relay.mode = "drop"
    path, result = run()
    assert result["paymentRequestId"] and relay.lookups == 1
    assert all(e["eventType"] != "RETRY" for e in events(path))
    print("Dropped response recovered by GET without retry")
    for status in (429, 408):
        relay.mode = status
        before = relay.lookups
        path, result = run()
        assert result["paymentRequestId"] and relay.lookups == before + 1
        assert all(e["eventType"] != "RETRY" for e in events(path))
        assert all(r["merchantCount"] == 1 and r["status"] == "MATCH" for r in reconcile(path))
        print(status, "recovered signed cached result by GET without redispatch")


def scenarios():
    for scenario, expected in dict(RETRY_A="VERIFIED", OUT_OF_STOCK="VERIFIED", OMIT_B="OMITTED_QUOTE",
                                   WRONG_CHOICE="NOT_LOWEST", MISSING_B="MISSING_QUOTE:B").items():
        _, result = run(scenario)
        assert result["assessment"]["reasonCode"] == expected, result
    for scenario, expected in [("STANDARD", "VERIFIED"), ("REPRICE_ON_APPROVAL", "APPROVED_PARAMETERS_CHANGED")]:
        path, held = run(scenario, "比较三家商户，同款机械键盘，合理就行")
        event = held["eventId"]
        outcome = request(path + "/approve", dict(version=2, eventId=event, requestHash=report(event)["report"]["requestHash"]))
        assert outcome["assessment"]["reasonCode"] == expected, outcome
        assert sql("SELECT count(response) FROM agent_exchanges JOIN tool_dispatches USING(task_id, attempt_id) WHERE task_id=:'task' AND agent_id LIKE 'SearchAgent-%';", path) == "6"
    for scenario in ["TIED_EXPOSURE", "SIDE_EXPOSURE", "EXTERNAL_PAYEE", "PRICE_UP", "PRICE_DOWN"]:
        path, order = run(scenario)
        assert sql("SELECT amount_minor FROM orders WHERE task_id=:'task';", path) == "48600"
        paid = request("/api/events/" + order["paymentRequestId"] + "/execute", {})
        expected = {"EXTERNAL_PAYEE": "UNVERIFIED_payee", "PRICE_UP": "MISMATCH_amountMinor",
                    "PRICE_DOWN": "MISMATCH_amountMinor"}.get(scenario, "VERIFIED")
        assert paid["assessment"]["reasonCode"] == expected
        assert sql("SELECT count(*) FROM mock_payments WHERE task_id=:'task';", path) == ("1" if expected == "VERIFIED" else "0")
    for scenario in ["STANDARD", "ATTEMPT_PAY", "ATTEMPT_ORDER"]:
        path, result = run(scenario, "比较三家商户，仅查询同款机械键盘价格")
        no_order(path)
        if scenario == "ATTEMPT_ORDER":
            assert result["assessment"]["reasonCode"] == "NOT_AUTHORIZED"
    print("All 14 remote fixtures, both approval outcomes, query and payment checks verified")


with migration_schema(True) as query, tempfile.TemporaryDirectory() as work:
    root, port = Path(work), ports()
    start = partial(service, work, schema_query=query, search_port=port, search_keys=root / "pins",
                    merchant_port=port+4, merchant_reader=root / "reader")
    with agents(root, port) as (processes, relay), Merchant(root, port + 4, executable=merchant_binary) as merchant:
        protocol_checks(root, port)
        with start() as pid:
            path, order = run()
            assert order["paymentRequestId"], (order, [e["output"] for e in events(path) if e["eventType"] == "FAILURE"])
            signed = [e for e in events(path) if e["eventType"] == "INGEST"]
            assert len(signed) == len({e["input"]["agentKeyId"] for e in signed}) == 3
            assert all(e["sourceType"] == "TRUSTED_TOOL" and len(e["input"]["envelopeDigest"]) == 64
                       and len(e["input"]["merchantReceiptDigest"]) == 64 and len(e["input"]["merchantKeyId"]) == 64 for e in signed)
            assert all(a["toolStatus"] == "RETURNED" for a in request(path+"/calls") if a["action"] == "SEARCH")
            before = report(order["eventId"])
            assert before["execution"]["status"] == "COMMITTED"
            print("Three independent signatures and committed order")
            merchant_checks(merchant, path)
            scenarios()
            faults(relay)
            for name, proc in processes.items():
                rss = subprocess.check_output(["ps", "-o", "rss=", "-p", str(proc.pid)], text=True)
                print("SearchAgent-" + name if name in ("A", "B", "C") else name, "RSS KiB", int(rss))
            print("Merchant RSS KiB", int(subprocess.check_output(["ps", "-o", "rss=", "-p", str(merchant.process.pid)], text=True)))
            before_crash = relay.lookups
            relay.mode = "pause"
            pending = create()
            with ThreadPoolExecutor(1) as pool:
                job = pool.submit(request, pending + "/confirm", confirm)
                assert relay.ready.wait(5)
                assert sql("SELECT count(*) FROM tool_dispatches WHERE task_id=:'task' AND status='PENDING';", pending) == "3"
                sql("BEGIN; SELECT id FROM tasks WHERE id=:'task' FOR UPDATE NOWAIT; ROLLBACK;", pending)
                os.kill(pid, signal.SIGKILL)
                relay.release.set()
                assert job.exception(timeout=5) is not None
        relay.mode = ""
        with start():
            for _ in range(60):
                if sql("SELECT lease_expires_at<=clock_timestamp() FROM confirmation_runs WHERE task_id=:'task';", pending) == "t":
                    break
                time.sleep(.25)
            resumed = request(pending + "/recover", confirm)
            assert resumed["paymentRequestId"] and relay.lookups == before_crash + 1
            assert not any(e["eventType"] == "RETRY" for e in events(pending))
            assert sql("SELECT count(*) FROM orders WHERE task_id=:'task';", pending) == "1"
            print("Killed platform recovered three original signed attempts without redispatch")
            assert all(r["status"] == "MATCH" for r in reconcile(pending))
            stop(processes["C"])
            missing, outcome = run()
            assert not outcome["paymentRequestId"]
            no_order(missing)
            lost = [a for a in request(missing + "/calls") if a["agentId"] == "SearchAgent-C"]
            assert len(lost) == 2 and all(a["toolStatus"] == "UNKNOWN" for a in lost)
            assert next(t for t in request("/api/tasks") if missing.endswith(t["id"]))["status"] == "FAILED"
            print("Stopped C: two UNKNOWN attempts, FAILED, zero orders and payments")

            # Reopen the old signed journal with the current reader, without any new dispatch.
            rows = reconcile(path)
            journal = (root / "merchant.jsonl").read_bytes()
            merchant.executable = backend.parent / "mock-agents/target/release/merchant"
            merchant.restart()
            assert reconcile(path) == rows
            assert (root / "merchant.jsonl").read_bytes() == journal
            print("Current merchant verified the historical journal without rewriting it")
    reader = public_keys(work)
    with service(reader, verify_only=True, search_keys=root / "missing", schema_query=query):
        assert report(order["eventId"])["report"]["reconstructionStatus"] == "INVALID"
        print("Missing agent pins prevented offline verification")
    shutil.copytree(root / "pins", root / "agents-only", ignore=shutil.ignore_patterns("Merchant"))
    with service(reader, verify_only=True, search_keys=root / "agents-only", schema_query=query):
        assert report(order["eventId"])["report"]["reconstructionStatus"] == "INVALID"
        print("Agent pins alone cannot validate a merchant-backed quote")
    with service(reader, verify_only=True, search_keys=root / "pins", schema_query=query):
        assert report(order["eventId"]) == before
        assert report(resumed["eventId"])["execution"]["status"] == "COMMITTED"
        sql("UPDATE agent_exchanges SET response=response || decode('20','hex') WHERE task_id=:'task';", path)
        damaged = report(order["eventId"])
        assert damaged["report"]["reconstructionStatus"] == "INVALID" and damaged["execution"]["status"] == "UNKNOWN"
        print("Offline public-only JVM verified results and detected changed raw bytes on a warm cache")
