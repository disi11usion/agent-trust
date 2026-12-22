"""Exercise the actual release switch on the isolated local stack without contacting GitHub."""
import os
import sys
import tempfile
from pathlib import Path
from unittest.mock import patch

from local import BASE, COMPOSE, HOST
from rehearse import compose, connect, confirm, request, sql, submit
from inspect_stack import topology

sys.path.insert(0, str(BASE / "pull"))
import update
from payload import same_schema, unpack


def verify():
    connect()
    os.chdir(HOST)
    update.STATE.mkdir(parents=True, exist_ok=True)
    if update.PENDING.exists() or update.PREVIOUS.exists():
        raise RuntimeError("Preserve the existing rehearsal recovery state")
    task, owner = submit()
    order = confirm(task, owner)
    assert order["paymentRequestId"]
    report = "/api/events/" + order["eventId"] + "/trace-report"
    before = request(report, cookie=owner)
    landing = request("/")
    assert b"AgentTrust" in landing
    db = compose("ps", "-q", "postgres")
    ids = {s: compose("ps", "-q", s) for s in [*update.WORKERS, "api", "edge"]}
    versions = []

    def restart_local():
        update.recreate(COMPOSE)
        assert db == compose("ps", "-q", "postgres")
        assert request("/api/tasks") == []
        page = request("/")
        for service, previous in ids.items():
            current = compose("ps", "-q", service)
            assert current and current != previous, service
            ids[service] = current
        if page == b"rehearsal-failed-candidate":
            versions.append("candidate")
            raise RuntimeError("Candidate failed HTTPS homepage check")
        assert page == landing
        versions.append("restored")

    # Only substitute the local Compose endpoint. Run the production rename and recovery path.
    with tempfile.TemporaryDirectory(dir=update.STATE) as tmp:
        candidate = unpack(BASE / "bundles/agent-trust-demo.tar.gz", Path(tmp), HOST)
        assert same_schema(update.ACTIVE, candidate)
        (candidate / "workbench/index.html").write_bytes(b"rehearsal-failed-candidate")
        with patch.object(update, "restart", restart_local):
            try:
                update.activate(candidate, "rehearsal-bad-version", True)
            except RuntimeError as failure:
                assert "Restored previous release" in str(failure), failure
            else:
                raise AssertionError("Unexpected activation")
    assert versions == ["candidate", "restored"]
    assert update.FAILED.read_text().strip() == "rehearsal-bad-version" and not update.PENDING.exists()
    assert request(report, cookie=owner) == before
    assert confirm(task, owner) == dict(order, replay=True)
    assert sql(f"SELECT count(*) FROM orders WHERE task_id='{task}'") == "1"
    assert sql(f"SELECT count(*) FROM mock_payments WHERE task_id='{task}'") == "0"
    assert all(r["status"] == "MATCH" for r in request(f"/api/tasks/{task}/reconciliation", cookie=owner)["entries"])
    topology()
    print("PASS real bundle rollback, 13 recreated services twice, same database, signed history and merchant calls")


if __name__ == "__main__":
    verify()
