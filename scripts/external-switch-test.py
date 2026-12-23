"""Upgrade historical EVID-57 (e59ae39) to the current verifier in the same schema."""
from external_fixture import fixture, User, QUERY, jar


def historical_57_upgrade(s):
    with s.platform(False) as port:
        old_task = User(port, QUERY)
    with s.platform(True) as port:
        old_task.port = port
        assert "mandate" not in old_task.confirm()
        assert old_task.api("/graph")["events"][0]["output"]["flow"] == "internal"
        external = User(port)
    with s.platform(False, listen=True) as port:
        external.port = port
        assert User(port).api("/graph")["events"][0]["output"]["flow"] == "internal"
        s.start(external.confirm())
        graph = external.wait(timeout=8)
        assert graph["run"]["assessment"]["decision"] == "ALLOW"
    with s.platform(False) as port:
        external.port = port
        before = external.report(graph["run"]["requestId"])
        assert graph["events"][0]["output"]["intakeVersion"] == "57"
        assert external.api("/graph") == graph

    with s.platform(artifact=jar) as port:
        external.port = port
        assert User(port).api("/graph")["events"][0]["output"]["intakeVersion"] == "58"
        assert external.report(graph["run"]["requestId"]) == before
        rejected = external.api("/confirm", dict(version=1, inputs="STANDARD"), 409)
        assert rejected["code"] == "RULES_CHANGED"
        assert external.api("/graph") == graph
        assert external.report(graph["run"]["requestId"])["report"]["integrity"]["signatureValid"]
    print("Historical EVID-57 upgrade: existing tasks retain both flows and the current JVM verifies the graph")


if __name__ == "__main__":
    with fixture(start_platform=False, legacy57=True) as stack:
        historical_57_upgrade(stack)
