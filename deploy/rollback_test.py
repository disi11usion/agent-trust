"""Exercise the actual release switch on the isolated local stack without contacting GitHub."""
import os
import sys
import tempfile
from pathlib import Path
from unittest.mock import patch

from rehearsal_engine import BASE, HOST, SERVICES, container
from podman_run import recreate
from rehearse import connect, confirm, request, sql, submit, verify_quotes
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
    db = container("postgres")
    assert set(SERVICES[1:]) == {*update.WORKERS, "api", "edge"}
    ids = {s: container(s) for s in SERVICES[1:]}
    versions = []

    def restart_local():
        recreate()
        assert db == container("postgres")
        assert request("/api/tasks") == []
        page = request("/")
        for service, previous in ids.items():
            current = container(service)
            assert current and current != previous, service
            ids[service] = current
        if page == b"rehearsal-failed-candidate":
            versions.append("candidate")
            raise RuntimeError("Candidate failed HTTPS homepage check")
        assert page == landing
        versions.append("restored")

    # Substitute native Podman for the host restart. Run the production rename and recovery path.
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
    verify_quotes(task, owner)
    topology()
    print("PASS real bundle rollback, 13 recreated services twice, same database, signed history and merchant calls")


if __name__ == "__main__":
    verify()
