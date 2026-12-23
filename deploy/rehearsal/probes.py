"""Check the actual containers without printing their environment or secrets."""
from base64 import b64decode
from concurrent.futures import ThreadPoolExecutor
from http.client import HTTPSConnection
import hashlib
import json
import ssl
import time
import uuid
from pathlib import Path
from stack import NETWORKS
from .runtime import (AGENTS, ENV, PROJECT, SERVICES, guard, output, container, infra,
                      name as container_name, owned, pod, wait)

FIELDS = ('{{.Config.User}} {{.HostConfig.ReadonlyRootfs}} {{.HostConfig.Memory}} '
          '{{.State.Health.Status}} {{json .HostConfig.PortBindings}}')


def topology():
    guard()
    names = {r.lower(): r for r in (*AGENTS, "Merchant", "Calendar", "Orchestrator")}
    services = set(SERVICES)
    assert set(owned("container")) == {container_name(s) for s in services}
    assert set(owned("pod")) == {pod(s) for s in services}
    assert services == {*names, "postgres", "edge", "api"}
    members, limits = {}, 0
    for name in sorted(services):
        identity = container(name)
        user, readonly, limit, status, ports = output("inspect", "-f", FIELDS, identity).split(" ", 4)
        assert int(user.split(":")[0]) > 0 and readonly == "true" and int(limit) > 0 and status == "healthy", name
        limits += int(limit)
        assert not json.loads(ports), name
        network_owner = infra(name)
        bindings = json.loads(output("inspect", "-f", "{{json .HostConfig.PortBindings}}", network_owner))
        if name != "edge":
            assert not bindings, name
        else:
            assert set(bindings) == {"80/tcp", "443/tcp"}
            assert bindings == {"80/tcp": [{"HostIp": "127.0.0.1", "HostPort": "8088"}],
                                "443/tcp": [{"HostIp": "127.0.0.1", "HostPort": "8443"}]}
        mounted = json.loads(output("inspect", "-f", "{{json .Mounts}}", identity))
        if name in names:
            files = {m["Destination"]: m for m in mounted}
            role = names[name]
            expected = {"/app/agent", "/keys/platform.pub", "/secrets/own.pk8"}
            if name in ("merchant", "calendar"):
                expected = {"/app/merchant", "/keys/platform.pub", "/secrets/own.pk8", "/secrets/reader", "/journal"}
                assert Path(files["/journal"]["Source"]).name == ("journal" if name == "merchant" else "calendar")
                assert Path(files["/secrets/reader"]["Source"]).name == ("reader" if name == "merchant" else "calendar-reader")
            elif name == "orchestrator":
                expected = {"/app/orchestrator", "/keys/platform.pub", "/secrets/own.pk8", "/pins", "/spent"}
            assert set(files) == expected, name
            assert Path(files["/secrets/own.pk8"]["Source"]).name == role + ".pk8"
            assert all(m["RW"] == (path in ("/journal", "/spent")) for path, m in files.items())
        networks = json.loads(output("inspect", "-f", "{{json .NetworkSettings.Networks}}", network_owner))
        for network in networks:
            assert network.startswith(PROJECT + "_")
            members.setdefault(network[len(PROJECT)+1:], set()).add(name)
    expected = {}
    for service, links in NETWORKS.items():
        for link in links:
            expected.setdefault(link, set()).add(service)
    assert members == expected, members
    assert set(owned("network")) == {PROJECT + "_" + net for net in expected}
    for name in members:
        if name != "edge":
            assert output("network", "inspect", "-f", "{{.Internal}}", PROJECT+"_"+name) == "true"
    assert limits <= 3072 * 1024**2
    print(f"PASS {len(services)} healthy non-root read-only application containers, isolated keys and networks, limits {limits//1024**2} MiB")
    return sorted(services)


def sample(service):
    # cgroup v2 includes file cache. Peaks need not be simultaneous.
    values = output("exec", container(service), "cat",
                    "/sys/fs/cgroup/memory.current", "/sys/fs/cgroup/memory.peak", "/sys/fs/cgroup/memory.max")
    current, peak, limit = map(int, values.split())
    assert 0 < current <= limit and 0 < peak <= limit
    return current, peak


def memory(services):
    with ThreadPoolExecutor(max_workers=6) as workers:
        values = list(workers.map(sample, services))
    current, peaks = [sum(column)/1024**2 for column in zip(*values)]
    for name, (value, peak) in zip(services, values):
        print(f"MEM {name} current={value/1024**2:.2f} peak={peak/1024**2:.2f} MiB")
    # Pause containers have no shell. Include their actual usage separately from application peaks.
    ids = [infra(service) for service in services]
    stats = output("stats", "--no-stream", "--format", "{{json .}}", *ids)
    samples = [json.loads(line) for line in stats.splitlines()]
    assert {row["ContainerID"] for row in samples} == set(ids)
    overhead = sum(row["MemUsage"] for row in samples) / 1024**2
    print(f"TOTAL {len(values)} pods app={current:.2f} infra={overhead:.2f} current={current+overhead:.2f}"
          f" sum-of-app-peaks={peaks:.2f} MiB")
    if peaks + overhead >= 3072:
        raise RuntimeError("Insufficient headroom for the 4 GiB demo budget")


def sql(statement):
    return output("exec", container("postgres"), "psql", "-XAt", "-v", "ON_ERROR_STOP=1",
                   "-U", "demo_app", "-d", "agent_trust_test", "-c", statement)


def request(path, data=None, cookie="", origin="https://localhost:8443", status=200, extra=None):
    headers = {"Content-Type": "application/json", "Origin": origin, **(extra or {})}
    if cookie:
        headers["Cookie"] = cookie
    body = data if data is None or isinstance(data, bytes) else json.dumps(data).encode()
    conn = HTTPSConnection("localhost", 8443, context=context, timeout=15)
    try:
        conn.request("GET" if data is None else "POST", path, body=body, headers=headers)
        response = conn.getresponse()
        raw = response.read()
        assert response.status == status, (path, status, response.status)
        if status == 202:
            assert json.loads(raw) == {"accepted": True}
        if status != 200:
            return
        if not path.startswith("/api/"):
            assert response.getheader("Content-Security-Policy")
            return raw
        assert "no-store" in response.getheader("Cache-Control", "")
        value = response.getheader("Set-Cookie")
        if value:
            assert all(flag in value for flag in ("Secure", "HttpOnly", "SameSite=Strict", "Path=/api"))
            return json.loads(raw), value.split(";")[0]
        return json.loads(raw)
    finally:
        conn.close()


def submit(meeting=False):
    body = ({"domain": "scheduling-v1", "originalRequest": "为ann,bob预约一个30分钟会议"}
            if meeting else {"originalRequest": "比较两家商户，购买最低价的同款机械键盘，预算500元"})
    proposal, token = request("/api/tasks", body)
    return str(uuid.UUID(proposal["task"]["id"])), token


def confirm(task, token, scenario="STANDARD"):
    return request(f"/api/tasks/{task}/confirm", {"version": 1, "inputs": scenario}, token)


def dispatch(permit, status=202):
    request("/run/v1/runs", b64decode(permit["mandate"], validate=True), status=status)


def wait_run(task, token, purpose="START"):
    # Keep graph reads bounded under the demo's per-client quota.
    for delay in (0.4, 0.6, 1, 2, 3, 4, 5, 5):
        time.sleep(delay)
        graph = request(f"/api/tasks/{task}/graph", cookie=token)
        assert graph["integrity"]["trusted"]
        run = graph["run"]
        assert run["purpose"] == purpose
        if run["state"] == "ENDED":
            return graph
        assert run["state"] == "RUNNING", run["state"]
    raise TimeoutError("Missing signed run end")


def review(event, token, denied=False):
    value = request(f"/api/events/{event}/trace-report", cookie=token)
    report, execution = value["report"], value["execution"]
    assert report["currentEventId"] == event
    assert all(report["integrity"][field] for field in
               ("signatureValid", "historyValid", "hashDagValid", "structuralIntegrity"))
    assert value["historicalAssessment"]["decision"] == ("DENY" if denied else "ALLOW")
    assert execution["fullHistoryVerified"] and execution["status"] == ("BLOCKED" if denied else "COMMITTED")
    assert bool(execution.get("resource")) != denied
    return value


def ledgers():
    return tuple(hashlib.sha256((ENV.parent / d / "executions.jsonl").read_bytes()).digest()
                 for d in ("journal", "calendar"))


def verify_rows(task, expected):
    task = str(uuid.UUID(task))
    assert sql(f"SELECT (SELECT count(*) FROM settlement_executions WHERE task_id='{task}'), "
               f"(SELECT count(*) FROM orders WHERE task_id='{task}'), "
               f"(SELECT count(*) FROM mock_payments WHERE task_id='{task}'), "
               f"(SELECT count(*) FROM meeting_bookings WHERE task_id='{task}')") == f"{expected}|0|0|0"


def restart():
    output("restart", container("api"))
    wait("api", "edge")


def connect():
    global context
    guard()
    assert sql("SELECT current_database(),current_user") == "agent_trust_test|demo_app"
    assert output("exec", container("api"), "printenv", "DEMO_DATABASE") == "agent_trust_test"
    assert output("port", container("edge"), "443/tcp") == "127.0.0.1:8443"
    ca = output("exec", container("edge"), "cat", "/data/caddy/pki/authorities/local/root.crt")
    context = ssl.create_default_context(cadata=ca)


def complete(task, token, meeting=False, visitor=None):
    permit = confirm(task, token)
    dispatch(permit)
    graph = wait_run(task, token)
    run = graph["run"]
    assert graph["events"][0]["output"]["intakeVersion"] == ("59" if meeting else "58")
    assert run["outcome"] == "COMPLETED" and not run["gaps"]
    events = [run["requestId"]]
    if not meeting:
        payment = run["paymentRequestId"]
        assert run["paymentAssessment"]["decision"] == "ALLOW"
        path = f"/api/events/{payment}/execute"
        if visitor:
            request(path, {}, visitor, status=404)
        payment_permit = request(path, {}, token)
        assert request(path, {}, token) == payment_permit
        dispatch(payment_permit)
        dispatch(payment_permit)
        paid = wait_run(task, token, "PAYMENT")
        assert paid["run"]["outcome"] == "COMPLETED" and not paid["run"]["gaps"]
        assert sum(e["eventType"] == "PAYMENT_CONFIRM" for e in paid["events"]) == 1
        events.append(payment)
    return task, token, events


def history(task, token, events):
    reports = [review(event, token) for event in events]
    verify_rows(task, len(events))
    agents = ["Calendar"] if len(events) == 1 else ["Merchant", "Merchant", "SearchAgent-A", "SearchAgent-B"]
    entries = request(f"/api/tasks/{task}/reconciliation", cookie=token)["entries"]
    assert sorted(e["agentId"] for e in entries) == agents and all(e["status"] == "MATCH" for e in entries)
    if len(events) == 2:
        paid = request(f"/api/events/{events[1]}/execute", {}, token)
        assert paid == {"completed": True, "executionId": reports[1]["execution"]["resource"]}
    return reports
