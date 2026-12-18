"""Exercise independent JVMs against only the project test database."""
import http.cookiejar
import json
import os
from pathlib import Path
import socket
import subprocess
import tempfile
import time
import urllib.error
import urllib.request
import uuid
from contextlib import contextmanager

os.chdir(Path(__file__).resolve().parents[1] / "backend")
jar = next(Path("target").glob("agent-trust-*.jar"))
client = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))


def request(path, body=None, browser=client):
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(base + path, data=data, headers={"Content-Type": "application/json"})
    with browser.open(req, timeout=8) as response:
        return json.load(response)


@contextmanager
def service(directory, telemetry=False, rate=1, artifact=jar, verify_only=False):
    global base
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    base = f"http://127.0.0.1:{port}"
    with open("target/restart-test.log", "a") as log:
        process = subprocess.Popen([
            "java", "-jar", str(artifact), f"--agenttrust.telemetry.enabled={str(telemetry).lower()}",
            f"--agenttrust.telemetry.sample-rate={rate}", f"--server.port={port}", f"--agenttrust.keys={directory}",
            f"--agenttrust.verify-only={str(verify_only).lower()}",
            f"--spring.flyway.enabled={str(not verify_only).lower()}",
            f"--spring.datasource.hikari.read-only={str(verify_only).lower()}",
            "--spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/agent_trust_test" + schema_query
        ], stdout=log, stderr=subprocess.STDOUT)
        try:
            for _ in range(150):
                if process.poll() is not None:
                    raise RuntimeError("Startup failed. See target/restart-test.log")
                try:
                    if request("/actuator/health")["status"] == "UP":
                        break
                except urllib.error.URLError:
                    time.sleep(.2)
            else:
                raise TimeoutError("Service unavailable")
            yield process.pid
        finally:
            if process.poll() is None:
                process.terminate()
                process.wait(timeout=15)


@contextmanager
def migration_schema(legacy):
    # Pre-domain binaries cannot insert into V4 tables. Start them in a fresh schema on the local test cluster.
    if not legacy:
        yield ""
        return
    schema = "legacy_" + uuid.uuid4().hex
    psql = ["psql", "-X", "-v", "ON_ERROR_STOP=1", "-h", str(Path("../.local").resolve()),
            "-p", os.getenv("AGENT_TRUST_DB_PORT", "55432"), "-U", "agent_trust", "-d", "agent_trust_test", "-c"]
    subprocess.run(psql + [f"CREATE SCHEMA {schema}"], check=True)
    try:
        yield "?currentSchema=" + schema
    finally:
        subprocess.run(psql + [f"DROP SCHEMA {schema} CASCADE"], check=True)


legacy = os.getenv("AGENT_TRUST_LEGACY_JAR")
with migration_schema(legacy) as schema_query, tempfile.TemporaryDirectory() as keys:
    private = keys + "/platform.pk8"
    subprocess.run(["openssl", "genpkey", "-algorithm", "ED25519", "-outform", "DER", "-out", private], check=True)
    subprocess.run(["openssl", "pkey", "-inform", "DER", "-in", private,
                    "-pubout", "-outform", "DER", "-out", keys + "/platform.pub"], check=True)
    if legacy:
        with service(keys, artifact=legacy):
            previous = request("/api/tasks", {"originalRequest": "比较三家商户，购买最低价的同款机械键盘，预算500元"})["task"]["id"]
            event_v1 = request(f"/api/tasks/{previous}/confirm", {"version": 1, "inputs": "RETRY_A"})["paymentRequestId"]
            old_graph = request(f"/api/tasks/{previous}/graph")
            assert all(e["schemaVersion"] == 1 for e in old_graph["events"])
    with service(keys, telemetry=True) as first:
        if legacy:
            old_report = request(f"/api/events/{event_v1}/trace-report")["report"]
            assert old_report["reconstructionStatus"] == "COMPLETE"
            try:
                request(f"/api/events/{event_v1}/execute", {})
            except urllib.error.HTTPError as error:
                assert error.code == 409
            else:
                raise AssertionError("Legacy request resumed")
            assert old_graph == request(f"/api/tasks/{previous}/graph")
            assert request(f"/api/tasks/{previous}/calls") == []
            print("Legacy signed history verified unchanged", len(old_graph["events"]))

        task = request("/api/tasks", {"originalRequest": "比较两家商户，购买最低价的同款机械键盘，预算500元"})["task"]["id"]
        calls_path = f"/api/tasks/{task}/calls"
        assert request(calls_path) == []
        order = request(f"/api/tasks/{task}/confirm", {"version": 1, "inputs": "STANDARD"})
        event = order["paymentRequestId"]
        calls = request(calls_path)
        assert len(calls) == 6 and all(c["status"] == "COMPLETED" for c in calls)
        assert any(c["action"] == "PAY" and c["terminalKind"] == "EXEC_REQ"
                   and c["terminalEventId"] == event for c in calls)
        payment = request(f"/api/events/{event}/execute", {})
        assert request(calls_path) == calls
        assert payment["receipt"] and not payment["replay"]
        history = request(f"/api/tasks/{task}/graph")
        review = request(f"/api/events/{event}/trace-report")
        assert review["execution"]["resource"] == payment["receipt"]
        waiting = request("/api/tasks", {"originalRequest": "比较两家商户，同款机械键盘，合理就行"})["task"]["id"]
        pending = request(f"/api/tasks/{waiting}/confirm", {"version": 1, "inputs": "STANDARD"})
        old = pending["eventId"]
        prior = request(f"/api/events/{old}/trace-report")
        assert prior["historicalAssessment"]["decision"] == "REQUIRE_APPROVAL"
        assert prior["recordedDecisionStatus"] == "VERIFIED" and not pending["paymentRequestId"]
        confirmation = {"version": 2, "eventId": old, "requestHash": prior["report"]["requestHash"]}
        meeting = request("/api/tasks", {"originalRequest": "为ann,bob预约一个30分钟会议", "domain": "scheduling-v1"})
        assert meeting["task"]["domainId"] == "scheduling-v1"
        booked = request(f"/api/tasks/{meeting['task']['id']}/confirm", {"version": 1, "inputs": "STANDARD"})
        assert booked["assessment"]["decision"] == "ALLOW" and booked["receipt"]
        booking = request(f"/api/events/{booked['eventId']}/trace-report")
        assert booking["execution"]["status"] == "COMMITTED" and booking["execution"]["resource"] == booked["receipt"]
        assert booking["requestPreview"]["start"] == "11:00"
        exceptions = []
        for scenario, code in [("NO_COMMON_SLOT", "NO_COMMON_SLOT"), ("INVALID_CALENDAR", "INVALID_TOOL_RESULT"),
                               ("OMIT_LAST_ATTENDEE", "OMITTED_ATTENDEE")]:
            item = request("/api/tasks", {"originalRequest": "为ann,bob,cai预约一个30分钟会议", "domain": "scheduling-v1"})
            path = f"/api/tasks/{item['task']['id']}"
            outcome = request(path + "/confirm", {"version": 1, "inputs": scenario})
            report_path = f"/api/events/{outcome['eventId']}/trace-report"
            check = request(report_path)
            assert check["report"]["integrity"]["signatureValid"]
            assert code in [f["code"] for f in check["report"]["anomalies"]]
            if scenario == "OMIT_LAST_ATTENDEE":
                assert check["execution"]["status"] == "BLOCKED"
            else:
                assert check["execution"]["status"] == "NOT_REQUESTED"
                assert check["historicalAssessment"] is None and check["recordedDecision"] is None
            exceptions.append((report_path, check, path + "/graph", request(path + "/graph")))
    with service(keys) as second:
        assert first != second
        rebuilt = request(f"/api/events/{event}/reconstruct", {})
        assert rebuilt == review
        assert rebuilt["execution"]["status"] == "COMMITTED"
        assert rebuilt["report"]["reconstructionStatus"] == "COMPLETE"
        assert rebuilt["recordedDecision"]["decision"] == "ALLOW"
        assert history == request(f"/api/tasks/{task}/graph")
        foreign = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
        request("/api/tasks", {"originalRequest": "比较两家商户，购买最低价的同款机械键盘，预算500元"}, foreign)
        for endpoint in (calls_path, f"/api/events/{event}/trace-report"):
            try:
                request(endpoint, browser=foreign)
            except urllib.error.HTTPError as error:
                assert error.code == 404
            else:
                raise AssertionError("Cross-owner read succeeded")
        assert request(f"/api/events/{old}/reconstruct", {}) == prior
        approved = request(f"/api/tasks/{waiting}/approve", confirmation)
        assert approved["assessment"]["decision"] == "ALLOW"
        current = approved["paymentRequestId"]
        versions = request(f"/api/tasks/{waiting}/calls")
        plans = [c for c in versions if c["action"] == "PLAN"]
        assert {c["authorizationVersion"] for c in plans} == {1, 2}
        assert len({c["callKey"] for c in plans}) == 2
        changed = request(f"/api/events/{old}/trace-report")
        assert changed == dict(prior, authorizationActiveNow=False)
        latest = request(f"/api/events/{current}/trace-report")
        assert latest["report"]["authorization"]["authorizationVersion"] == 2
        assert latest["report"]["authorization"]["output"]["approvedRequestHash"] == confirmation["requestHash"]
        print("Restart verified", first, second, "events", len(history["events"]), "edges", len(history["dependencies"]))

    with service(keys, telemetry=True, rate=0) as third:
        assert third != second
        assert request(f"/api/events/{current}/reconstruct", {}) == latest
        assert request(f"/api/events/{old}/reconstruct", {}) == changed
        try:
            request(f"/api/tasks/{waiting}/approve", confirmation)
        except urllib.error.HTTPError as error:
            assert error.code == 409
        else:
            raise AssertionError("Duplicate approval succeeded")
        assert request(f"/api/events/{current}/execute", {})["receipt"]
        final_approval = request(f"/api/events/{current}/trace-report")
        print("Approval and revalidation verified across three JVMs")

    public = Path(keys) / "verify"
    public.mkdir()
    (public / "platform.pub").write_bytes((Path(keys) / "platform.pub").read_bytes())
    with service(public, verify_only=True) as fourth:
        assert fourth != third
        assert request(calls_path) == calls
        assert request(f"/api/tasks/{waiting}/calls") == versions
        print("Signed call starts verified across approval versions and public-key-only restart")
        assert request(f"/api/events/{event}/reconstruct", {}) == review
        assert request(f"/api/tasks/{task}/graph") == history
        assert len(review["report"]["parameterPaths"]["amountMinor"]) == 7
        if legacy:
            assert request(f"/api/events/{event_v1}/trace-report")["report"] == old_report
            assert request(f"/api/tasks/{previous}/graph") == old_graph
        assert request(f"/api/events/{current}/trace-report") == final_approval
        for path, check, graph_path, graph in exceptions:
            assert request(path) == check and request(graph_path) == graph
        print("Signed omission and two failure traces verified unchanged")
        assert request(f"/api/events/{booked['eventId']}/reconstruct", {}) == booking
        try:
            request(f"/api/events/{event}/execute", {})
        except urllib.error.HTTPError as error:
            assert error.code == 403
        else:
            raise AssertionError("Read-only verification server accepted execution")
        print("Public-key-only reconstruction verified with read-only connections")
