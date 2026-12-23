"""Upgrade historical EVID-57 (e59ae39) to the current verifier. Retain the recorded flow and read-only evidence."""
from external_fixture import fixture, User, QUERY, jar

with fixture(start_platform=False, legacy57=True) as s:
    with s.platform(False) as port:
        old_task=User(port,QUERY)
    with s.platform(True) as port:
        old_task.port=port
        assert "mandate" not in old_task.confirm()
        assert old_task.api("/graph")["events"][0]["output"]["flow"]=="internal"
        external=User(port)
    with s.platform(False, listen=True) as port:
        external.port=port
        assert User(port).api("/graph")["events"][0]["output"]["flow"]=="internal"
        s.start(external.confirm())
        graph=external.wait(timeout=8)
        assert graph["run"]["assessment"]["decision"]=="ALLOW"
    with s.platform(False) as port:
        external.port=port
        before=external.report(graph["run"]["requestId"])
        assert graph["events"][0]["output"]["intakeVersion"]=="57"
        assert external.api("/graph")==graph
    # Upgrade the very same schema and verify with the new artifact.
    with s.platform(False,artifact=jar) as port:
        external.port=port
        assert external.report(graph["run"]["requestId"])==before
        external.api("/confirm",dict(version=1,inputs="STANDARD"),409)
        assert external.api("/graph")==graph
        assert external.report(graph["run"]["requestId"])["report"]["integrity"]["signatureValid"]
    print("Historical EVID-57 upgrade: existing tasks retain both flows; fresh JVM verifies complete graph")
