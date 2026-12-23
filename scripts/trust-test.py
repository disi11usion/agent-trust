"""Exercise key rotation and a complete logical rollback of a disposable test schema."""
from functools import partial
from hashlib import sha256
import os
from pathlib import Path
import re
import subprocess
import tempfile

from restart_fixture import generate_keys, migration_schema, public_keys
from legacy_runtime import backend, request, service

os.chdir(backend)


def reject(start, keys, manifest, reason):
    log = Path("target/restart-test.log")
    offset = log.stat().st_size
    try:
        with start(keys, anchors=manifest, verify_only=True):
            raise AssertionError("Unexpected startup with invalid history")
    except RuntimeError as failure:
        assert reason.encode() in log.read_bytes()[offset:], failure
    print("Startup rejected:", reason)


def pin(path, task):
    line = request(f"/api/tasks/{task}/checkpoint")["line"]
    path.write_text(line + "\n")
    return int(line.split()[2])


with migration_schema(True) as query, tempfile.TemporaryDirectory() as work:
    schema = query.removeprefix("?currentSchema=")
    if not re.fullmatch(r"legacy_[0-9a-f]{32}", schema):
        raise ValueError("Expected a disposable schema")
    db = ["-h", str(Path("../.local").resolve()), "-p", os.getenv("AGENT_TRUST_DB_PORT", "55432"),
          "-U", "agent_trust", "-d", "agent_trust_test"]
    start = partial(service, schema_query=query)
    root = Path(work)
    old, new = root / "old", root / "new"
    for folder in (old, new):
        folder.mkdir()
        generate_keys(str(folder))
    archive = new / "trusted"
    archive.mkdir()
    public = (old / "platform.pub").read_bytes()
    name = sha256(public).hexdigest() + ".pub"
    (archive / name).write_bytes(public)
    snapshot = root / "before.dump"
    before, after, missing = root / "prefix", root / "paid", root / "extra"
    body = {"originalRequest": "比较两家商户，购买最低价的同款机械键盘，预算500元"}
    with start(old):
        task = request("/api/tasks", body)["task"]["id"]
        order = request(f"/api/tasks/{task}/confirm", {"version": 1, "inputs": "STANDARD"})
        event = order["paymentRequestId"]
        assert pin(before, task) == 25
    subprocess.run(["pg_dump", *db, "-Fc", "--schema", schema, "-f", snapshot], check=True)
    with start(new, anchors=before):
        receipt = request(f"/api/events/{event}/execute", {})["receipt"]
        assert receipt and pin(after, task) == 27
        history = request(f"/api/tasks/{task}/events")
        assert len({e["keyId"] for e in history}) == 2
        second = request("/api/tasks", body)["task"]["id"]
        assert pin(missing, second) == 1
    reader = public_keys(str(new))
    reject(start, reader, after, "UNVERIFIED_HISTORY")
    (reader / "trusted").mkdir()
    (reader / "trusted" / name).write_bytes(public)
    with start(reader, anchors=after, verify_only=True):
        report = request(f"/api/events/{event}/trace-report")
        assert report["execution"]["resource"] == receipt
        assert request(f"/api/tasks/{task}/checkpoint")["line"] == after.read_text().strip()
        assert len(request(f"/api/tasks/{task}/calls")) == 6
    print("Mixed signing keys verified with archived public key")
    # Restore only the private schema generated above. No other database or schema is replaced.
    subprocess.run(["psql", "-X", *db, "-v", "ON_ERROR_STOP=1", "-c", f"DROP SCHEMA {schema} CASCADE"], check=True)
    subprocess.run(["pg_restore", *db, "--exit-on-error", "--single-transaction", snapshot], check=True)
    with start(reader, verify_only=True):
        report = request(f"/api/events/{event}/trace-report")
        assert report["report"]["integrity"]["signatureValid"]
        assert report["execution"]["status"] == "PROPOSED"
    reject(start, reader, after, "ANCHOR_TRUNCATED")
    reject(start, reader, missing, "ANCHOR_TASK_MISSING")
