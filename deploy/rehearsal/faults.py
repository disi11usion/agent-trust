"""Inject faults only into the local EVID-60 stack; always restore the affected service or link."""
from concurrent.futures import ThreadPoolExecutor
from contextlib import chdir
from pathlib import Path
import sys
import tempfile
import time
from unittest.mock import patch

from stack import recreate
from .runtime import BASE, ENV, HOST, PROJECT, SERVICES, container, infra, run as podman, start, stop
from .probes import (complete, confirm, connect, dispatch, history, ledgers, memory, request, restart,
                     review, submit, topology, verify_rows, wait_run)


def verify_blocked(name, expected):
    task, owner = submit()
    before = ledgers()
    dispatch(confirm(task, owner))
    graph = wait_run(task, owner)
    assert graph["events"][-1]["output"]["status"] == "FAILED" and not graph["proposals"], name
    retries = [c["callee"] for e in graph["events"] if e["eventType"] == "RETRY"
               for c in graph["events"] if c["eventType"] == "ACCEPT" and c["attemptId"] == e["attemptId"]]
    assert sorted(retries) == expected, retries
    assert not any(e["eventType"] == "EXEC_RESULT" for e in graph["events"])
    verify_rows(task, 0)
    assert before == ledgers()
    print("PASS", name, "bounded retries", retries, "no execution")


def unavailable(service):
    task, token = submit()
    permit = confirm(task, token)
    path = f"/api/tasks/{task}/graph"
    graph = request(path, cookie=token)
    before = ledgers()
    stop(service)
    try:
        if service == "api":
            request(path, cookie=token, status=503)
            # Admission is local. The runner cannot register calls without the platform.
            dispatch(permit)
            time.sleep(1)
        else:
            dispatch(permit, status=502)
    finally:
        start(service)
    assert request(path, cookie=token) == graph
    verify_rows(task, 0)
    assert ledgers() == before
    if service == "orchestrator":
        dispatch(permit)
        result = wait_run(task, token)
        assert result["events"][-1]["output"]["status"] == "COMPLETED"
        review(result["proposals"][0]["id"], token)
        verify_rows(task, 1)
    print("PASS", service, "unavailable, no execution during outage, service restored")


def disconnected():
    target = infra("searchagent-b")
    network = PROJECT + "_quote1"
    podman("network", "disconnect", network, target)
    try:
        verify_blocked("network partition B", ["SearchAgent-B"])
    finally:
        podman("network", "connect", "--alias", "searchagent-b", network, target)


def journeys():
    return complete(*submit()), complete(*submit(True), meeting=True)


def check(jobs):
    return [history(*job) for job in jobs]


def run():
    connect()
    restart()
    jobs = journeys()
    before = check(jobs)
    services = topology()
    # Restart before the read burst to give it a separate DemoGuard window.
    restart()

    def read(_):
        _, owner, (_, payment) = jobs[0]
        assert review(payment, owner) == before[0][1]

    with ThreadPoolExecutor(max_workers=8) as pool:
        list(pool.map(read, range(24)))
    memory(services)
    unavailable("api")
    unavailable("orchestrator")
    stop("merchant")
    try:
        verify_blocked("merchant", ["SearchAgent-A", "SearchAgent-B"])
    finally:
        start("merchant")
    disconnected()
    restart()
    assert check(jobs) == before
    check(journeys())
    print("PASS original reports, both independent ledgers and fresh executions after reconnect")


def rollback():
    # Load the same standalone updater modules installed on the host.
    sys.path.insert(0, str(BASE / "pull"))
    try:
        import update
        from payload import same_schema, unpack
    finally:
        sys.path.pop(0)
    connect()
    restart()
    with chdir(HOST):
        check_switch(update, same_schema, unpack)


def check_switch(update, same_schema, unpack):
    update.STATE.mkdir(parents=True, exist_ok=True)
    if update.PENDING.exists() or update.PREVIOUS.exists():
        raise RuntimeError("Preserve the existing rehearsal recovery state")
    jobs = journeys()
    before = check(jobs)
    journal = ledgers()
    spent = set((ENV.parent / "spent").iterdir())
    assert spent
    landing = request("/", trace=True)
    assert b"AgentTrust" in landing
    db = container("postgres")
    assert set(SERVICES[1:]) == {*update.WORKERS, "api", "edge"}
    ids = {s: container(s) for s in SERVICES[1:]}
    versions = []

    def restart_local():
        recreate()
        assert db == container("postgres")
        assert request("/api/tasks") == []
        for path in ("/api/agents", "/trace-api/agents"):
            agents = request(path)
            assert agents and all(a["agentId"] for a in agents)
        page = request("/", trace=True)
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
        candidate = unpack(BASE / "bundles/agent-trust-demo.tar.gz", Path(tmp), BASE)
        assert same_schema(update.ACTIVE, candidate)
        (candidate / "trace/dist/index.html").write_bytes(b"rehearsal-failed-candidate")
        with patch.object(update, "restart", restart_local):
            try:
                update.activate(candidate, "rehearsal-bad-version", True)
            except RuntimeError as failure:
                assert "Restored previous release" in str(failure), failure
            else:
                raise AssertionError("Unexpected activation")
    assert versions == ["candidate", "restored"]
    assert update.FAILED.read_text().strip() == "rehearsal-bad-version" and not update.PENDING.exists()
    assert (ENV.parent / "spent").is_dir() and set((ENV.parent / "spent").iterdir()) == spent
    assert check(jobs) == before and ledgers() == journal
    check(journeys())
    topology()
    print(f"PASS real bundle rollback, {len(ids)} recreated services twice, same database, signed history, "
          "both ledgers, spent mandates and new executions")
