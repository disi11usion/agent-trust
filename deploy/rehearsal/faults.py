"""Inject faults only into the local DIST-46 stack; always restore the affected service or link."""
from concurrent.futures import ThreadPoolExecutor
from contextlib import chdir
from pathlib import Path
import sys
import tempfile
from unittest.mock import patch

from local import recreate
from .runtime import BASE, HOST, PROJECT, SERVICES, container, infra, run as podman, start, stop
from .probes import connect, restart, request, submit, confirm, sql, verify_quotes, topology, memory


def verify_blocked(name, expected):
    task, owner = submit()
    result = confirm(task, owner)
    graph = request(f"/api/tasks/{task}/graph", cookie=owner)
    errors = [e for e in graph["events"] if e["eventType"] == "FAILURE"]
    assert errors and not result.get("paymentRequestId"), name
    assert {e["agentId"] for e in errors} == expected, errors
    assert not any(e["eventType"] == "EXEC_RESULT" for e in graph["events"])
    assert sql(f"SELECT (SELECT count(*) FROM orders WHERE task_id='{task}'), "
               f"(SELECT count(*) FROM mock_payments WHERE task_id='{task}')") == "0|0"
    print("PASS", name, [e["agentId"] for e in errors], "no order or payment")


def stopped(name):
    stop(name)
    try:
        verify_blocked(name, {"ComparisonAgent"} if name == "comparisonagent" else {"SearchAgent-A", "SearchAgent-B"})
    finally:
        start(name)


def disconnected():
    target = infra("searchagent-b")
    network = PROJECT + "_searchagent-b"
    podman("network", "disconnect", network, target)
    try:
        verify_blocked("network partition B", {"SearchAgent-B"})
    finally:
        podman("network", "connect", "--alias", "searchagent-b", network, target)


def run():
    connect()
    restart()
    task, owner = submit()
    outcome = confirm(task, owner)
    assert outcome["paymentRequestId"]
    report = "/api/events/" + outcome["eventId"] + "/trace-report"
    before = request(report, cookie=owner)
    assert before["execution"]["status"] == "COMMITTED"
    meeting, attendee = submit(True)
    assert confirm(meeting, attendee)["receipt"]
    services = topology()

    def read(_):
        assert request(report, cookie=owner) == before

    with ThreadPoolExecutor(max_workers=8) as pool:
        list(pool.map(read, range(24)))
    memory(services)
    stopped("comparisonagent")
    stopped("merchant")
    disconnected()
    restart()
    assert request(report, cookie=owner) == before
    assert confirm(task, owner) == dict(outcome, replay=True)
    assert sql(f"SELECT count(*) FROM orders WHERE task_id='{task}'") == "1"
    assert sql(f"SELECT count(*) FROM mock_payments WHERE task_id='{task}'") == "0"
    verify_quotes(task, owner)
    recovered, token = submit()
    assert confirm(recovered, token)["paymentRequestId"]
    print("PASS platform restart, original receipt, merchant journal and new order after reconnect")


def rollback():
    # Load the same standalone updater modules installed on the host.
    sys.path.insert(0, str(BASE / "pull"))
    try:
        import update
        from payload import same_schema, unpack
    finally:
        sys.path.pop(0)
    connect()
    with chdir(HOST):
        check_switch(update, same_schema, unpack)


def check_switch(update, same_schema, unpack):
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
