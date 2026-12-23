"""Exercise independent JVMs against only the project test database."""
import http.cookiejar
import json
import os
import tempfile
import urllib.error
import urllib.request
from functools import partial

from restart_fixture import generate_keys, migration_schema, public_keys
from legacy_runtime import backend, request, service as start_server

os.chdir(backend)
legacy = os.getenv("AGENT_TRUST_LEGACY_JAR")
with migration_schema(legacy) as schema_query, tempfile.TemporaryDirectory() as keys:
    service = partial(start_server, schema_query=schema_query)
    generate_keys(keys)
    if legacy:
        with service(keys, artifact=legacy):
            previous = request("/api/tasks", {"originalRequest": "比较三家商户，购买最低价的同款机械键盘，预算500元"})["task"]["id"]
            event_v1 = request(f"/api/tasks/{previous}/confirm", {"version": 1, "inputs": "RETRY_A"})["paymentRequestId"]
            old_graph = request(f"/api/tasks/{previous}/graph")
            assert all(e["schemaVersion"] == 1 for e in old_graph["events"])
    with service(keys, telemetry=True) as first:
        if legacy:
            old_review = request(f"/api/events/{event_v1}/trace-report")
            assert old_review["rules"]["status"] == "UNRECORDED"
            old_report = old_review["report"]
            assert old_report["reconstructionStatus"] == "COMPLETE"
            try:
                request(f"/api/events/{event_v1}/execute", {})
            except urllib.error.HTTPError as error:
                assert error.code == 409 and json.load(error)["code"] == "RULES_CHANGED"
            else:
                raise AssertionError("Legacy request resumed")
            assert old_graph == request(f"/api/tasks/{previous}/graph")
            assert request(f"/api/tasks/{previous}/calls") == []
            print("Legacy signed history verified unchanged", len(old_graph["events"]))

        task = request("/api/tasks", {"originalRequest": "比较两家商户，购买最低价的同款机械键盘，预算500元"})["task"]["id"]
        denied = request("/api/tasks", {"originalRequest": "比较三家商户，仅查询同款机械键盘价格"})["task"]["id"]
        rejection_path = f"/api/tasks/{denied}/rejected-attempts"
        request(f"/api/tasks/{denied}/confirm", {"version": 1, "inputs": "ATTEMPT_PAY"})
        rejections = request(rejection_path)
        assert len(rejections) == 1 and rejections[0]["attempt"]["reasonCode"] == "ACTION_OUTSIDE_AUTHORIZATION"
        tied = request("/api/tasks", {"originalRequest": "比较三家商户，购买最低价的同款机械键盘，预算500元"})["task"]["id"]
        candidate = request(f"/api/tasks/{tied}/confirm", {"version": 1, "inputs": "TIED_EXPOSURE"})
        risk_path = f"/api/events/{candidate['paymentRequestId']}/trace-report"
        risk = request(risk_path)
        assert risk["report"]["riskSignals"][0]["level"] == "EXPOSURE"
        assert risk["historicalAssessment"]["decision"] == "ALLOW"
        source = risk["report"]["riskSignals"][0]["sourceEventId"]
        forward_path = f"/api/tasks/{tied}/sources/{source}/requests"
        forward = request(forward_path)
        assert [hit["requestId"] for hit in forward["requests"]] == [candidate["eventId"], candidate["paymentRequestId"]]
        assert forward["requests"][-1]["signals"] == risk["report"]["riskSignals"]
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
        advice = request(f"/api/events/{event}/analysis", {})
        assert advice["suggestion"] == {"focus": "LINEAGE", "status": "SUGGESTED"}
        history = request(f"/api/tasks/{task}/graph")
        review = request(f"/api/events/{event}/trace-report")
        assert review["execution"]["resource"] == payment["receipt"]
        assert review["rules"]["status"] == "MATCH" and review["decisionDetailsStatus"] == "VERIFIED"
        assert review["recordedFindings"] == []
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
        recovered = request(f"/api/tasks/{task}/recover", {"version": 1, "inputs": "STANDARD"})
        assert recovered == dict(order, replay=True)
        assert request(f"/api/tasks/{task}/graph") == history
        rebuilt = request(f"/api/events/{event}/reconstruct", {})
        assert rebuilt == review
        assert rebuilt["execution"]["status"] == "COMMITTED"
        assert rebuilt["report"]["reconstructionStatus"] == "COMPLETE"
        assert rebuilt["recordedDecision"]["decision"] == "ALLOW"
        assert history == request(f"/api/tasks/{task}/graph")
        foreign = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
        request("/api/tasks", {"originalRequest": "比较两家商户，购买最低价的同款机械键盘，预算500元"}, foreign)
        for endpoint in (rejection_path, calls_path, forward_path, f"/api/events/{event}/trace-report"):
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

    # The last process receives no signing key and must reconstruct from persisted evidence alone.
    with service(public_keys(keys), verify_only=True) as fourth:
        assert fourth != third
        assert request(rejection_path) == rejections
        assert request(risk_path) == risk
        assert request(forward_path) == forward
        print("Verified signed rejection and exposure path in public-only JVM")
        try:
            request(f"/api/events/{event}/analysis", {})
        except urllib.error.HTTPError as error:
            assert error.code == 403
        else:
            raise AssertionError("Read-only server accepted analysis")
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
        # Read through the verifier again after each rejected write, including both grant versions.
        approved_history = request(f"/api/tasks/{waiting}/graph")
        tasks = request("/api/tasks")
        statuses = {}
        for path, body in (
            (f"/api/tasks/{task}/confirm", {"version": 1, "inputs": "STANDARD"}),
            (f"/api/tasks/{waiting}/approve", confirmation),
            (f"/api/tasks/{task}/revoke", {"version": 1}),
            (f"/api/events/{event}/execute", {}),
        ):
            try:
                request(path, body)
            except urllib.error.HTTPError as error:
                statuses[path] = error.code
            else:
                raise AssertionError(f"Read-only verification server accepted {path}")
            assert request("/api/tasks") == tasks
            assert request(f"/api/tasks/{task}/graph") == history
            assert request(f"/api/tasks/{waiting}/graph") == approved_history
            assert request(f"/api/events/{event}/trace-report") == review
            assert request(f"/api/events/{current}/trace-report") == final_approval
        assert list(statuses.values()) == [403] * 4, statuses
        print("Public-key-only reconstruction verified with read-only connections")
