"""Upgrade both domains in place. Only the pinned historical JVM may write internal facts."""
from external_fixture import User, fixture, jar, exchange
from legacy_runtime import internal
import json

with fixture(start_platform=False, settlement=True, historical=True) as s:
    with s.platform(False, artifact=internal()) as port:
        pending = User(port)
        paid = User(port)
        order = paid.confirm()
        pay = order["paymentRequestId"]
        exchange(port, f"/api/events/{pay}/execute", {}, paid.browser)
        waiting = User(port)
        target = waiting.confirm()["paymentRequestId"]
        meeting = User(port, "为ann,bob,cai预约一个30分钟会议", "scheduling-v1")
        booking = meeting.confirm()["eventId"]
        before = [(u, u.api("/graph"), {e: u.report(e) for e in events})
                  for u, events in ((paid, [order["eventId"], pay]), (meeting, [booking]),
                                    (pending, []), (waiting, [target]))]
        counts = s.sql("SELECT (SELECT count(*) FROM orders),(SELECT count(*) FROM mock_payments),"
                       "(SELECT count(*) FROM meeting_bookings)")
        assert counts == "2|1|1"
    with s.platform(False, artifact=jar) as port:
        assert User(port).api("/graph")["events"][0]["output"]["flow"] == "external"
        assert "external" not in json.loads(exchange(port, "/api/tasks", browser=meeting.browser))[0]
        body = dict(version=1, inputs="STANDARD")
        for u, action in ((pending, "/confirm"), (waiting, "/recover"), (meeting, "/revoke")):
            assert u.api(action, body if action != "/revoke" else {"version": 1}, 409)["code"] == "RULES_CHANGED"
        assert json.loads(exchange(port, f"/api/events/{target}/execute", {}, waiting.browser, 409))["code"] == "RULES_CHANGED"
        for u, graph, reports in before:
            assert u.api("/graph") == graph
            for event, report in reports.items():
                assert u.report(event) == report and report["report"]["integrity"]["signatureValid"]
        assert s.sql("SELECT (SELECT count(*) FROM orders),(SELECT count(*) FROM mock_payments),"
                     "(SELECT count(*) FROM meeting_bookings)") == counts
        print("Four identical graphs and four reports. Four writes refused. Historical ledgers unchanged.")
