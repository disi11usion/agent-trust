"""Create an old purchase before switching to the public-key-only candidate."""
import json
from pathlib import Path
from sys import argv

from scripts.integration.manifest_test import running
from scripts.integration.scenarios60 import User
from scripts.integration.wire60 import exchange
from scripts.settlement.verdict_binding import restart_read_only


def verify(baseline):
    def previous(s, apps):
        args = apps[0].command
        s.candidate, args[2] = args[2], str(baseline)

    with running(configure=previous) as s:
        user = User(s)
        user.launch(user.confirm())
        user.launch(user.again(user.wait()["proposals"][1]))
        events = user.wait()["events"]
        receipt = [e for e in events if e["eventType"] == "EXEC_RESULT"][-1]
        path = f'/trace-api/events/{receipt["id"]}/trace-report'

        def read():
            return json.loads(exchange(s.base + 18, path, browser=user.browser))

        def originals():
            return s.sql("""SELECT e.id,e.event_hash,e.history_hash,sha256(e.signed_reply),
                            sha256(m.raw_body),sha256(c.raw_body),sha256(d.raw_body)
                            FROM execution_events e
                            LEFT JOIN evidence_messages m ON m.event_id=e.id
                            LEFT JOIN client_messages c ON c.event_id=e.id
                            LEFT JOIN task_declarations d ON d.event_id=e.id ORDER BY e.event_no""")

        before, hashes = read(), originals()
        assert len(hashes.splitlines()) == len(events)
        print("Baseline ready", len(events), "events", flush=True)
        s.apps["Platform"].command[2] = s.candidate
        s.restart("Platform")
        assert s.sql("select max(version::int) from flyway_schema_history where success") == "27"
        restart_read_only(s)
        after = read()
        assert hashes == originals()
        for key in ("integrity", "authorizationHistory", "authorizationContext",
                    "backwardTrace", "fieldGraph", "driftAnalysis"):
            assert before[key] == after[key], key
        for old, row in zip(events, after["events"], strict=True):
            if old["eventType"] == "VERDICT":
                decision = row["decision"]
                if "decision" in old:
                    assert decision["status"] == "MATCH" and decision["policyChanged"]
                    assert decision["historicalReplay"] == old.pop("decision")["historicalReplay"]
                else:
                    assert decision["status"] == "LEGACY_UNBOUND"
            assert all(row[k] == v for k, v in old.items()), old["eventNo"]
        print("Legacy history, originals, grant, graph, receipt basis and field lineage identical")


if __name__ == "__main__":
    verify(Path(argv[1]).resolve(strict=True))
