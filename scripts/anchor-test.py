"""Use isolated PostgreSQL data, independent public-key JVMs and disposable anchor storage."""
from concurrent.futures import ThreadPoolExecutor
from functools import partial
import os
from pathlib import Path
import re
import subprocess
import tempfile
import shutil
import urllib.error
import time

from restart_fixture import generate_keys, migration_schema, public_keys
from legacy_runtime import backend, jar, request, service

os.chdir(backend)


def command(interval=0, enroll=False):
    return ["java", "-jar", str(jar), "--spring.main.web-application-type=none",
            "--spring.datasource.hikari.read-only=true", "--spring.flyway.enabled=false",
            "--spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test" + query,
            "--agenttrust.verify-only=true", f"--agenttrust.keys={reader}", "--agenttrust.publish-anchors=true",
            f"--agenttrust.anchors={mirror}", f"--agenttrust.anchor-guard={guard}",
            f"--agenttrust.anchor-interval-ms={interval}", f"--agenttrust.anchor-enroll={str(enroll).lower()}"]


def publish(error=None):
    result = subprocess.run(command(), stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=45, text=True)
    if error:
        assert result.returncode != 0 and error in result.stdout, result.stdout[-2000:]
        return
    assert result.returncode == 0 and "ANCHOR_PUBLISHED" in result.stdout, result.stdout[-2000:]
    return "ANCHOR_PUBLISHED changed=true" in result.stdout


def wait_for(process, condition):
    end = time.monotonic() + 30
    while not condition():
        if process.poll() is not None or time.monotonic() > end:
            raise AssertionError("Witness stopped or timed out. See target/anchor-worker.log")
        time.sleep(.1)


with migration_schema(True) as query, tempfile.TemporaryDirectory() as work:
    schema = query.removeprefix("?currentSchema=")
    if not re.fullmatch(r"legacy_[0-9a-f]{32}", schema):
        raise ValueError("Expected a disposable schema")
    db = ["-h", str(Path("../.local").resolve()), "-p", os.getenv("AGENT_TRUST_DB_PORT", "55432"),
          "-U", "agent_trust", "-d", "agent_trust_test"]
    root = Path(work)
    generate_keys(work)
    reader = public_keys(work)
    guard = root / "guard"
    guard.mkdir()
    mirror = root / "manifest"
    backup = root / "before.dump"
    body = {"originalRequest": "比较两家商户，购买最低价的同款机械键盘，预算500元"}
    start = partial(service, schema_query=query)
    with start(root):
        task = request("/api/tasks", body)["task"]["id"]
        path = f"/api/tasks/{task}"
    # Provision the initial floor explicitly from a public-only reader.
    with start(reader, verify_only=True):
        seed = request(path + "/checkpoint")["line"] + "\n"
        assert seed.split()[2] == "1"
        mirror.write_text(seed)
        (guard / "0.pins").write_text(seed)
    with start(root, anchors=mirror, guard=guard):
        order = request(path + "/confirm", {"version": 1, "inputs": "STANDARD"})
        event = order["paymentRequestId"]
        assert request(f"/api/events/{event}/trace-report")["execution"]["status"] == "PROPOSED"
        with ThreadPoolExecutor(max_workers=2) as pool:
            assert sorted(pool.map(lambda _: publish(), range(2))) == [False, True]
        prefix = mirror.read_text()
        assert prefix.split()[2] == "25" and not (guard / "2.pins").exists()
        print("Concurrent public-key publishers advanced exactly once")
        # Recreate the state after the journal link and before the mirror rename.
        mirror.write_text(seed)
        assert not publish() and mirror.read_text() == prefix
        subprocess.run(["pg_dump", *db, "-Fc", "--schema", schema, "-f", backup], check=True)
        with open("target/anchor-worker.log", "w") as log:
            process = subprocess.Popen(command(1000, True), stdout=log, stderr=subprocess.STDOUT)
            try:
                wait_for(process, lambda: "ANCHOR_PUBLISHED changed=false" in Path(log.name).read_text())
                payment = request(f"/api/events/{event}/execute", {})
                wait_for(process, lambda: f"{task} 27 " in mirror.read_text())
                second = request("/api/tasks", body)["task"]["id"]
                wait_for(process, lambda: f"{second} 1 " in mirror.read_text())
                assert request(f"/api/events/{event}/execute", {})["receipt"] == payment["receipt"]
                assert len(request(path + "/events")) == 27
            finally:
                process.terminate()
                process.wait(timeout=15)
        print("Polling observed payment and enrolled a new task without a service restart")
    final = mirror.read_text()
    assert len(final.splitlines()) == 2 and (guard / "3.pins").exists()
    mirror.write_text(seed)
    publish("ANCHOR_MANIFEST_MISMATCH")
    mirror.write_text(final)
    # Roll back only this run's isolated application schema. Guard and reader remain independent.
    subprocess.run(["psql", "-X", *db, "-v", "ON_ERROR_STOP=1", "-c", f"DROP SCHEMA {schema} CASCADE"], check=True)
    subprocess.run(["pg_restore", *db, "--exit-on-error", "--single-transaction", backup], check=True)
    # Check both errors separately via the existing static-pin regression. Either one must stop this publisher.
    outcome = subprocess.run(command(), stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=45, text=True)
    assert outcome.returncode != 0 and any(code in outcome.stdout for code in
            ("ANCHOR_TRUNCATED", "ANCHOR_TASK_MISSING")), outcome.stdout[-2000:]
    assert mirror.read_text() == final and not (guard / "4.pins").exists()
    print("Rejected stale mirror and database rollback without lowering guard")


    # Simulate a live service whose local guard view catches up after a stale snapshot was cached.
    replica = root / "replica"
    replica.mkdir()
    local = root / "replica-manifest"
    local.write_text(prefix)
    for version in ("0.pins", "1.pins"):
        shutil.copyfile(guard / version, replica / version)
    with start(root, anchors=local, guard=replica):
        report_path = f"/api/events/{event}/trace-report"
        initial = request(path + "/graph")
        assert request(report_path)["execution"]["status"] == "PROPOSED"
        for version in ("2.pins", "3.pins"):
            shutil.copyfile(guard / version, replica / version)
        local.write_text(final)
        integrity = request(report_path)["report"]["integrity"]
        assert integrity["signatureValid"] and "ANCHOR_TRUNCATED" in integrity["unverifiedSegments"]
        try:
            request(f"/api/events/{event}/execute", {})
        except urllib.error.HTTPError as error:
            assert error.code == 409
        else:
            raise AssertionError("An old payment request reached the ledger")
        assert request(path + "/graph") == initial
        assert not next(t for t in request("/api/tasks") if t["id"] == task)["paid"]
        print("Hot verifier observed newer guard, HTTP 409, no new decision or payment")
