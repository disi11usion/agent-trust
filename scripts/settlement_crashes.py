"""Crash barriers exist only in the test merchant, test schema and local HTTP relay."""
from base64 import b64decode
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from http.client import RemoteDisconnected
from threading import Event
import os
import signal
import subprocess

from external_fixture import exchange
from restart_server import backend
from settlement_relay import after_replay, relay
from settlement_support import CONCLUSIONS, EXECUTIONS, MERCHANT, Payment, eventually, post, verified


def halt(process):
    assert process.poll() is None
    process.kill()
    assert process.wait(timeout=5) == -signal.SIGKILL


def merchant_crashes(s):
    for stage in ("before-write", "after-sync", "before-report", "before-ack"):
        p = Payment(s)
        marker = s.root / stage
        s.merchant.restart(override=dict(E58_FAULT=stage, E58_MARKER=str(marker)))
        call = p.register()
        with ThreadPoolExecutor(1) as pool:
            job = pool.submit(p.execute, call)
            eventually(lambda: marker.exists() and marker.read_text().strip() == stage, stage, 8)
            assert not job.done()
            halt(s.merchant.process)
            assert isinstance(job.exception(timeout=5), (RemoteDisconnected, ConnectionError))
        assert p.count("settlement_conclusions") == 1
        assert p.count("settlement_executions") == int(stage == "before-ack")
        original = p.check_ledger(int(stage != "before-write"))
        s.merchant.restart()
        if original:
            assert p.committed() == original  # Restart must report without another call.
        else:
            assert p.status()["state"] == "AWAITING_RECEIPT"
            assert p.execute(call)["status"] == "EXECUTED"
        eventually(lambda: p.execute(call)["status"] == "EXECUTED", "merchant did not recover ACK")
        assert p.committed() == b64decode(p.execute(call)["execution"])
        assert p.count("settlement_conclusions") == 1 + int(stage == "before-write")
        print("Merchant SIGKILL", stage, "recovered with one payment", flush=True)
    before_delivery(s)


def before_delivery(s):
    # Interrupt even earlier than the local before-ack barrier, with the response still in transit.
    p = Payment(s)
    intercepted = []

    def intercept(path, raw):
        if path == EXECUTIONS and verified(s.root / "merchant", "execution-receipt", raw)["requestId"] == p.target:
            ack = exchange(s.evidence, path, raw)
            assert verified(s.root, "execution-ack", ack)["requestId"] == p.target
            intercepted.append((raw, ack))
            halt(s.merchant.process)
            return 503, b""

    call = p.register()
    with relay(s, intercept), ThreadPoolExecutor(1) as pool:
        job = pool.submit(p.execute, call)
        assert isinstance(job.exception(timeout=5), (RemoteDisconnected, ConnectionError))
        assert len(intercepted) == 1
        assert p.count("settlement_executions") == 1
    raw, ack = intercepted[0]
    eventually(lambda: p.execute(call)["status"] == "EXECUTED", "missing ACK after restart")
    answer = p.execute(call)
    assert b64decode(answer["receipt"]) == ack and b64decode(answer["execution"]) == raw == p.committed()
    assert p.count("settlement_conclusions") == 1
    print("Merchant SIGKILL with ACK in transit: recovered identical receipt and ACK", flush=True)


@contextmanager
def barrier(s):
    # Block AFTER INSERT, before JDBC can send COMMIT. The schema's relation OID is
    # unique among concurrent fixtures. Closing psql releases the lock even on error.
    schema = s.query.removeprefix("?currentSchema=")
    assert schema.startswith("legacy_") and schema[7:].isalnum()
    args = ["psql", "-XAtq", "-v", "ON_ERROR_STOP=1", "-h", str(backend.parent / ".local"),
            "-p", os.getenv("AGENT_TRUST_DB_PORT", "55432"), "-U", "agent_trust",
            "-d", "agent_trust_test", "-v", "schema=" + schema]
    with subprocess.Popen(args, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as holder:
        try:
            holder.stdin.write("""
                SET search_path TO :"schema";
                CREATE FUNCTION test_pause() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    PERFORM pg_advisory_xact_lock(TG_RELID::bigint);
                    RETURN NEW;
                END; $$;
                CREATE TRIGGER pause_payment AFTER INSERT ON settlement_executions
                    FOR EACH ROW EXECUTE FUNCTION test_pause();
                SELECT pg_advisory_lock('settlement_executions'::regclass::oid::bigint);
                SELECT 'ready';
            """)
            holder.stdin.flush()
            assert holder.stdout.readline() == "\n" and holder.stdout.readline() == "ready\n"
            yield
        finally:
            holder.stdin.close()
            assert holder.wait(timeout=5) == 0


def uncommitted(s):
    with s.platform():
        p = Payment(s)
        call = p.register()
        with barrier(s), ThreadPoolExecutor(1) as pool:
            job = pool.submit(p.execute, call)
            eventually(lambda: s.sql("""
                SELECT count(*) FROM pg_locks
                WHERE locktype='advisory' AND NOT granted AND database=(SELECT oid FROM pg_database
                    WHERE datname=current_database()) AND objid='settlement_executions'::regclass::oid
            """) == "1", "JDBC insert did not reach the barrier", 6)
            halt(s.platform_proc)
            assert job.result(timeout=5)["status"] == "PENDING"
        assert p.count("settlement_executions") == 0
        original = p.check_ledger(1)
    with s.platform():
        assert p.committed() == original
    print("Platform SIGKILL before receipt commit: rolled back and automatically redelivered", flush=True)


def lost_reply(s, path):
    dropped, retried = [], Event()

    def drop(endpoint, raw):
        # A durable receipt is retried while the deliberately killed JVM is still offline.
        if dropped and endpoint == path == EXECUTIONS:
            assert s.platform_proc.poll() == -signal.SIGKILL
            assert raw == dropped[0][0]
            retried.set()
            return 503, b""
        if endpoint != path or dropped:
            return
        envelope = exchange(s.evidence, endpoint, raw)
        kind = "conclusion" if endpoint == CONCLUSIONS else "execution-ack"
        message = verified(s.root, kind, envelope)
        if message["requestId"] != p.target:
            return 200, envelope
        if endpoint == CONCLUSIONS:
            assert message["value"] == "TRUSTED"
        dropped.append((raw, envelope))
        halt(s.platform_proc)
        return 503, b""

    p = Payment(s)
    call = p.register()
    with after_replay(s, drop):
        status, body = post(s.merchant.port, MERCHANT, call)
        assert len(dropped) == 1 and s.platform_proc.returncode == -signal.SIGKILL
        assert p.count("settlement_conclusions") == 1
        if path == CONCLUSIONS:
            assert status >= 400 and p.count("settlement_executions") == 0
            p.check_ledger(0)
        else:
            assert status == 200 and b"PENDING" in body and p.count("settlement_executions") == 1
            assert retried.wait(5), "Missing background delivery during the outage"
            assert p.check_ledger(1) == dropped[0][0]

    def verify_after_restart():
        raw, original = dropped[0]
        assert exchange(s.evidence, path, raw) == original
        if path == CONCLUSIONS:
            assert p.execute(call)["status"] == "EXECUTED"
        eventually(lambda: p.execute(call)["status"] == "EXECUTED", "receipt not recovered")
        p.committed()
        assert p.count("settlement_conclusions") == 1 + int(path == CONCLUSIONS)
        print("Platform SIGKILL after", path, "byte-identical replay, one payment", flush=True)

    return verify_after_restart


def lost_replies(s, prepare=None):
    # Reuse live JVMs between crashes. Each lost response still requires a fresh JVM.
    with s.platform():
        if prepare:
            prepare(s)
        check_conclusion = lost_reply(s, CONCLUSIONS)
    with s.platform():
        check_conclusion()
        check_receipt = lost_reply(s, EXECUTIONS)
    with s.platform():
        check_receipt()


def platform_crashes(s):
    with s.platform():
        p = Payment(s)
        call = p.register()
        halt(s.platform_proc)
    status, _ = post(s.merchant.port, MERCHANT, call)
    assert status >= 400 and p.count("settlement_conclusions") == 0
    p.check_ledger(0)
    print("Platform offline, merchant did not execute", flush=True)
    lost_replies(s)
    uncommitted(s)
