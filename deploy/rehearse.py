"""Only operate on the dedicated local Compose rehearsal and synthetic test data."""
from concurrent.futures import ThreadPoolExecutor
from http.client import HTTPSConnection
import json
import ssl
import subprocess
import time
import uuid

from local import HOST as ROOT, COMPOSE, guard
BASE = "https://localhost:8443"


def compose(*args):
    return subprocess.check_output(COMPOSE + list(args), cwd=ROOT, text=True).strip()


def sql(statement):
    return compose("exec", "-T", "postgres", "psql", "-XAt", "-v", "ON_ERROR_STOP=1",
                   "-U", "demo_app", "-d", "agent_trust_test", "-c", statement)


def request(path, data=None, cookie="", origin=BASE, status=200, extra=None):
    headers = {"Content-Type": "application/json", "Origin": origin, **(extra or {})}
    if cookie:
        headers["Cookie"] = cookie
    body = None if data is None else json.dumps(data).encode()
    conn = HTTPSConnection("localhost", 8443, context=context, timeout=15)
    try:
        conn.request("GET" if data is None else "POST", path, body=body, headers=headers)
        response = conn.getresponse()
        raw = response.read()
        assert response.status == status, (path, status, response.status)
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


def verify_quotes(task, owner):
    entries = request(f"/api/tasks/{task}/reconciliation", cookie=owner)["entries"]
    assert sorted((e["agentId"], e["status"]) for e in entries) == [
        ("SearchAgent-A", "MATCH"), ("SearchAgent-B", "MATCH")]


def restart():
    compose("restart", "api")
    compose("up", "-d", "--wait", "--wait-timeout", "120")


def connect():
    global context
    guard()
    if not __debug__:
        raise RuntimeError("Run without Python optimization")
    assert sql("SELECT current_database(),current_user") == "agent_trust_test|demo_app"
    assert compose("exec", "-T", "api", "printenv", "DEMO_DATABASE") == "agent_trust_test"
    assert compose("port", "edge", "443") == "127.0.0.1:8443"
    ca = compose("exec", "-T", "edge", "cat", "/data/caddy/pki/authorities/local/root.crt")
    context = ssl.create_default_context(cadata=ca)


if __name__ == "__main__":
    connect()
    restart()
    assert b"AgentTrust" in request("/")
    request("/actuator/health", status=404)
    request("/api/tasks", {}, origin="https://wrong.invalid", status=403)
    request("/api/tasks", {"originalRequest": "a" * 40000}, status=413)
    task, owner = submit()
    other, visitor = submit()
    assert [v["id"] for v in request("/api/tasks", cookie=visitor)] == [other]
    request(f"/api/tasks/{task}/graph", cookie=visitor, status=404)
    payment = confirm(task, owner)["paymentRequestId"]
    verify_quotes(task, owner)
    action = f"/api/events/{payment}/execute"
    report = f"/api/events/{payment}/trace-report"
    request(action, {}, visitor, status=404)
    receipt = request(action, {}, owner)["receipt"]
    assert request(action, {}, owner)["replay"]
    request(f"/api/events/{payment}/analysis", {}, owner)
    assert request(report, cookie=owner)["execution"]["resource"] == receipt
    denied = confirm(other, visitor, "WRONG_CHOICE")
    keep = f"/api/events/{denied['eventId']}/trace-report"
    assert request(keep, cookie=visitor)["historicalAssessment"]["decision"] == "DENY"
    meeting, attendee = submit(True)
    assert confirm(meeting, attendee)["receipt"]
    assert sql("SELECT count(*) FROM agent_exchanges WHERE response IS NOT NULL") != "0"
    assert sql(f"SELECT count(*) FROM meeting_bookings WHERE task_id='{meeting}'") == "1"
    print("PASS HTTPS, origin, size, secure sessions, isolation, payment replay, denial and booking")
    restart()
    assert request(report, cookie=owner)["execution"]["resource"] == receipt

    def read(_):
        start = time.perf_counter()
        review = request(report, cookie=owner)
        assert review["recordedDecisionStatus"] == "VERIFIED"
        return (time.perf_counter() - start) * 1000

    with ThreadPoolExecutor(max_workers=8) as pool:
        times = sorted(pool.map(read, range(24)))
    print(f"PASS restart, 24 reads / 8 workers, local HTTPS median {(times[11]+times[12])/2:.1f} ms")
    # Exercise the creation window without trusting client-supplied proxy headers.
    if time.time() % 60 > 55:
        time.sleep(6)
    for index in range(5):
        request("/api/tasks", {"originalRequest": "比较两家商户，购买最低价的同款机械键盘，预算500元"},
                extra={"X-Demo-Client": f"192.0.2.{index}"})
    request("/api/tasks", {}, status=429, extra={"X-Demo-Client": "192.0.2.9"})
    sql(f"UPDATE tasks SET created_at=now()-interval '25 hours' WHERE id IN ('{task}','{meeting}')")
    print(sql("EXPLAIN (ANALYZE, BUFFERS) SELECT id FROM tasks WHERE created_at < now()-interval '24 hours' "
              "ORDER BY created_at,id LIMIT 100 FOR UPDATE SKIP LOCKED"))
    restart()
    for _ in range(20):
        if sql(f"SELECT count(*) FROM tasks WHERE id IN ('{task}','{meeting}')") == "0":
            break
        time.sleep(1)
    else:
        raise RuntimeError("Expiry failed")
    request(report, cookie=owner, status=404)
    assert request(keep, cookie=visitor)["recordedDecisionStatus"] == "VERIFIED"
    print("PASS spoof-resistant quota, full expiry of two domains, retained signed task")
