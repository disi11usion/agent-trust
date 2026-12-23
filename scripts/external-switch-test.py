"""Restart the only JVM between defaults. Retain the recorded flow and read-only evidence."""
from external_fixture import fixture, User, QUERY

with fixture(start_platform=False) as s:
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
        assert external.api("/graph")==graph
        assert external.report(graph["run"]["requestId"])["report"]["integrity"]["signatureValid"]
    print("One JVM at a time: existing tasks retain both flows; fresh JVM verifies complete graph")
