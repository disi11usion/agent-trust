"""Check the actual containers without printing their environment or secrets."""
from base64 import b64decode
from concurrent.futures import ThreadPoolExecutor
from http.client import HTTPSConnection
import re
from urllib.parse import urlencode
import socket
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
    assert services == {*names, "postgres", "edge", "api","business","trace"}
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
        if name in ("business","trace"):
            destinations={m["Destination"] for m in mounted}
            expected_files={"/app","/secrets/query"} | ({"/secrets/business.pk8"} if name=="business" else set())
            if "/gateway" in destinations:
                expected_files.add("/gateway")
            assert destinations==expected_files
            assert all(m["RW"]==(m["Destination"]=="/gateway") for m in mounted)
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
            expected.add("/contract.json")
            assert Path(files["/contract.json"]["Source"]).name == role+".json"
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
    # Check IP isolation too: a missing DNS alias alone is insufficient.
    def isolated(source, target, link, port):
        interfaces = json.loads(output("inspect","-f","{{json .NetworkSettings.Networks}}",infra(target)))
        address = interfaces[PROJECT + "_" + link]["IPAddress"]
        probe = """const [host, port] = process.argv.slice(-2);
        const net = require("node:net");
        const socket = net.connect({host,port:Number(port)});
        socket.setTimeout(1200);
        socket.on("connect",()=>process.exit(1));
        socket.on("error",()=>process.exit(0));
        socket.on("timeout",()=>process.exit(0));"""
        output("exec",container(source),"bun","-e",probe,address,str(port))
    for app in ("business","trace"):
        isolated(app,"postgres","data",5432)
    isolated("trace","orchestrator","run",19101)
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


def request(path, data=None, cookie="", origin="https://localhost:8443", status=200, extra=None, cache=None, trace=None):
    headers = {"Content-Type": "application/json", "Origin": origin, **(extra or {})}
    if cookie:
        headers["Cookie"] = cookie["agent_trust_viewer" if path.startswith("/trace-api/") else "agent_trust_owner"]
    body = data if data is None or isinstance(data, bytes) else json.dumps(data).encode()
    if trace is None:
        trace = path.startswith("/trace-api/")
    conn = HTTPSConnection("trace.localhost" if trace else "localhost", 8443, context=context, timeout=15)
    # Preserve TLS hostname verification without relying on local DNS for *.localhost.
    conn._create_connection = lambda address, *args: socket.create_connection(("127.0.0.1", 8443), *args)
    try:
        conn.request("GET" if data is None else "POST", path, body=body, headers=headers)
        response = conn.getresponse()
        raw = response.read()
        assert response.status == status, (path, status, response.status)
        if cache is not None:
            assert response.headers.get_all("Cache-Control") == [cache], (path, response.getheader("Cache-Control"))
        if status == 202:
            assert json.loads(raw) == {"accepted": True}
        if status == 303:
            assert response.getheader("Location") == "/"
            return checked_cookie(response, "agent_trust_viewer", "/trace-api")
        if path == "/api/handoff" and status == 200:
            assert response.getheader("Referrer-Policy") == "strict-origin"
            assert "no-store" in response.getheader("Cache-Control")
            return re.search(rb'name="subject" value="([a-f0-9]{64})"', raw)[1]
        if status != 200:
            return
        if path == "/api/runs":
            assert json.loads(raw) == {"declared": True}
            return
        if not path.startswith(("/api/","/trace-api/")):
            assert response.getheader("Content-Security-Policy")
            return raw
        assert "no-store" in response.getheader("Cache-Control", "")
        if path=="/api/tasks" and data is not None:
            cookies = {"agent_trust_owner": checked_cookie(response, "agent_trust_owner", "/api")}
            subject = request("/api/handoff", cookie=cookies)
            cookies["agent_trust_viewer"] = request("/trace-api/session", urlencode({"subject": subject}).encode(),
                status=303, extra={"Content-Type":"application/x-www-form-urlencoded"})
            return json.loads(raw),cookies
        return json.loads(raw)
    finally:
        conn.close()


def checked_cookie(response, name, scope):
    value, = response.headers.get_all("Set-Cookie") or []
    assert value.startswith(name + "=") and "domain=" not in value.lower()
    assert all(flag in value.lower() for flag in ("secure", "httponly", "samesite=strict", "path=" + scope))
    return value.split(";")[0]


def submit(meeting=False):
    body = {"originalRequest": "为ann,bob预约一个30分钟会议" if meeting else "比较两家商户，购买最低价的同款机械键盘，预算500元"}
    proposal, token = request("/api/tasks", body)
    dispatch(proposal, 200)
    return str(uuid.UUID(proposal["taskId"])), token


def confirm(task, token, scenario="STANDARD"):
    view = request(f"/api/tasks/{task}/intent-view", cookie=token)
    return request(f"/api/tasks/{task}/confirm", {"version": 1, "fixture": scenario,
                   "declarationDigest": view["declarations"][-1]["digest"]}, token)


def dispatch(permit, status=202):
    request("/api/runs", b64decode(permit["mandate"], validate=True), status=status)


def wait_run(task, token):
    # Keep graph reads bounded under the demo's per-client quota.
    for delay in (0.4, 0.6, 1, 2, 3, 4, 5, 5):
        time.sleep(delay)
        graph = request(f"/api/tasks/{task}/graph", cookie=token)
        assert graph["integrity"]["trusted"]
        run = graph
        if run["state"] == "ENDED":
            return graph
        assert run["state"] == "RUNNING", run["state"]
    raise TimeoutError("Missing signed run end")


def review(event, token, denied=False):
    started = time.time_ns() // 1_000_000
    value = request(f"/trace-api/events/{event}/trace-report", cookie=token)
    assert value["currentEventId"] == event and value["integrity"]["trusted"]
    assert value["backwardTrace"]["focusEventId"] == event and value["backwardTrace"]["ancestorEventIds"]
    proposal, = [p for p in value["proposals"] if p["id"] == event]
    assert proposal["assessment"]["value"] == ("DEVIATION" if denied else "TRUSTED")
    assert proposal["executed"] == (not denied)
    # Check the live assessment clock separately. Keep every signed timestamp in the restart comparison.
    eligibility = value["completeness"]["executionEligibility"]
    assert eligibility["source"] == "CURRENT_REQUEST" and eligibility["requestEventId"] == event
    assessed = eligibility.pop("evaluationTime")
    assert started <= assessed <= time.time_ns() // 1_000_000
    return value


def ledgers():
    return tuple(hashlib.sha256((ENV.parent / d / "executions.jsonl").read_bytes()).digest()
                 for d in ("journal", "calendar"))


def verify_rows(task, expected):
    task = str(uuid.UUID(task))
    assert sql(f"SELECT count(*) FROM execution_events WHERE task_id='{task}' AND event_type='EXEC_RESULT'") == str(expected)


def restart():
    output("restart", container("api"))
    wait("api")
    output("restart",container("business"),container("trace"))
    wait("business","trace","edge")


def connect():
    global context
    guard()
    assert sql("SELECT current_database(),current_user") == "agent_trust_test|demo_app"
    assert output("exec", container("api"), "printenv", "DEMO_DATABASE") == "agent_trust_test"
    assert output("port", container("edge"), "443/tcp") == "127.0.0.1:8443"
    ca = output("exec", container("edge"), "cat", "/data/caddy/pki/authorities/local/root.crt")
    context = ssl.create_default_context(cadata=ca)
    for _ in range(32):
        if len(request("/api/agents")) == len(AGENTS)+3:
            return
        time.sleep(1)
    raise TimeoutError("Missing approved manifests")


def complete(task, token, meeting=False, visitor=None):
    permit = confirm(task, token)
    dispatch(permit)
    graph = wait_run(task, token)
    assert not graph["gaps"] and graph["events"][-1]["output"]["status"] == "COMPLETED"
    events = [graph["proposals"][0]["id"]]
    if not meeting:
        payment = graph["proposals"][1]
        assert payment["assessment"]["value"] == "NEEDS_APPROVAL"
        path = "/api/events/" + payment["id"] + "/confirm"
        body = {"requestHash": payment["requestHash"]}
        if visitor:
            request(path, body, visitor, status=404)
        permit = request(path, body, token)
        assert request(path, body, token) == permit
        dispatch(permit)
        dispatch(permit)
        paid = wait_run(task, token)
        assert not paid["gaps"] and all(p["executed"] for p in paid["proposals"])
        assert sum(e["eventType"] == "RECONFIRM" for e in paid["events"]) == 1
        events.append(payment["id"])
    return task, token, events


def history(task, token, events):
    reports = [review(event, token) for event in events]
    verify_rows(task, len(events))
    agents = ["Calendar"] if len(events) == 1 else ["Merchant"] * 4
    entries = request(f"/trace-api/tasks/{task}/reconciliation", cookie=token)["entries"]
    assert sorted(e["agentId"] for e in entries) == agents and all(e["status"] == "MATCH" for e in entries)
    return reports
