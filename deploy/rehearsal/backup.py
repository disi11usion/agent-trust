"""Round-trip the rehearsal database, identities, both journals and run markers in isolation."""
from pathlib import Path
import subprocess
import tempfile

from snapshot import ARCHIVES, pipe, quiesce, resume, snapshot
from .probes import connect, sql
from .runtime import HOST, SERVICES, container, output, wait

DATA = HOST / "private/rehearsal"
QUERY = "SELECT count(*), count(signature), (SELECT count(*) FROM execution_events WHERE event_type='EXEC_RESULT') FROM execution_events"
RESTORE = """
initdb -A trust -D /tmp/check-db >/dev/null
pg_ctl -D /tmp/check-db -o "-k /tmp -c listen_addresses=" -l /tmp/pg.log -w start >/dev/null
createdb -h /tmp agent_trust_test
pg_restore -h /tmp --no-owner --no-acl --exit-on-error -d agent_trust_test
psql -XAt -h /tmp -d agent_trust_test -c "$1"
"""


def verify(tmp):
    cert, key = tmp / "cert", tmp / "key"
    subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:3072", "-nodes", "-days", "1",
                    "-subj", "/CN=LocalRehearsal", "-keyout", key, "-out", cert],
                   stderr=subprocess.PIPE, check=True)

    def decrypt(part, command):
        return pipe(["openssl", "cms", "-decrypt", "-binary", "-inform", "DER",
                     "-in", tmp / (part + ".cms"), "-recip", cert, "-inkey", key], command)

    db = container("postgres")
    image = output("inspect", "-f", "{{.Image}}", db)
    try:
        quiesce()
        expected = sql(QUERY)
        events, signed, receipts = map(int, expected.split("|"))
        assert events == signed and events > 0 and receipts > 0
        snapshot(DATA, "agent_trust_test", db, cert, tmp)
        for part, paths in ARCHIVES.items():
            decrypt(part, ["tar", "-xf", "-", "-C", tmp])
            for path in paths:
                subprocess.run(["diff", "-qr", tmp / path, DATA / path], check=True)
        assert (tmp / "journal/calls.jsonl").stat().st_size > 0
        for directory in ("journal", "calendar"):
            assert (tmp / directory / "executions.jsonl").stat().st_size > 0
        assert any((tmp / "spent").iterdir())
        assert (tmp / "executors.json").is_file()
        assert len(list((tmp / "contracts").glob("*.json"))) == 13
        for contract in (tmp / "contracts").glob("*.json"):
            import hashlib
            name = hashlib.sha256(contract.read_bytes()).hexdigest() + ".json"
            assert (tmp / "agents" / contract.stem / "contracts" / name).read_bytes() == contract.read_bytes()
    finally:
        resume()
        wait(*SERVICES)

    restored = decrypt("database", ["podman", "run", "--rm", "-i", "--network", "none", "--user",
                                  "postgres", "--read-only", "--memory", "768m", "--tmpfs", "/tmp:rw,mode=1777",
                                  image, "bash", "-euc", RESTORE, "--", QUERY])
    assert restored.decode() == expected
    print("PASS encrypted identities, journals, ledgers, run markers and database restore; events|signed|receipts =", expected)


def run():
    connect()
    wait(*SERVICES)
    with tempfile.TemporaryDirectory() as work:
        verify(Path(work))
