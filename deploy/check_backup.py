"""Round-trip the local rehearsal's database, credentials and merchant journal in isolation."""
from pathlib import Path
import subprocess
import tempfile

from rehearse import connect, sql
from rehearsal_engine import HOST, SERVICES, container, output, start, stop, wait

DATA = HOST / "private/rehearsal"
QUERY = "SELECT count(*), count(signature) FROM execution_events"
RESTORE = """
initdb -A trust -D /tmp/check-db >/dev/null
pg_ctl -D /tmp/check-db -o "-k /tmp -c listen_addresses=" -l /tmp/pg.log -w start >/dev/null
createdb -h /tmp agent_trust_test
pg_restore -h /tmp --no-owner --no-acl --exit-on-error -d agent_trust_test
psql -XAt -h /tmp -d agent_trust_test -c "$1"
"""


def pipe(source, destination):
    # Never put a plaintext dump on disk. Check both ends even if the consumer saw a valid EOF.
    with subprocess.Popen(source, stdout=subprocess.PIPE) as producer:
        try:
            result = subprocess.check_output(destination, stdin=producer.stdout)
        finally:
            producer.stdout.close()
        if producer.wait():
            raise subprocess.CalledProcessError(producer.returncode, source)
        return result.strip()


def verify(tmp):
    cert, key = tmp / "cert", tmp / "key"
    subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:3072", "-nodes", "-days", "1",
                    "-subj", "/CN=LocalRehearsal", "-keyout", key, "-out", cert],
                   stderr=subprocess.PIPE, check=True)

    def encrypt(part, command):
        pipe(command, ["openssl", "cms", "-encrypt", "-binary", "-aes-256-gcm",
                       "-outform", "DER", "-out", tmp / (part + ".cms"), cert])

    def decrypt(part, command):
        return pipe(["openssl", "cms", "-decrypt", "-binary", "-inform", "DER",
                     "-in", tmp / (part + ".cms"), "-recip", cert, "-inkey", key], command)

    db = container("postgres")
    image = output("inspect", "-f", "{{.Image}}", db)
    try:
        stop("edge", "api")
        stop("merchant")
        expected = sql(QUERY)
        events, signed = map(int, expected.split("|"))
        assert events == signed and events > 0
        encrypt("database", ["podman", "exec", db, "pg_dump", "-U", "demo_app",
                             "-d", "agent_trust_test", "-Fc", "--no-owner", "--no-acl"])
        for part, paths in (("signing", ["keys", "roles", "pins", "reader"]), ("merchant", ["journal"])):
            encrypt(part, ["tar", "-C", DATA, "-cf", "-", *paths])
            decrypt(part, ["tar", "-xf", "-", "-C", tmp])
            for path in paths:
                subprocess.run(["diff", "-qr", tmp / path, DATA / path], check=True)
        assert (tmp / "journal/calls.jsonl").stat().st_size > 0
    finally:
        for role in ("merchant", "api", "edge"):
            if output("inspect", "-f", "{{.State.Running}}", container(role)) != "true":
                start(role)
        wait(*SERVICES)

    restored = decrypt("database", ["podman", "run", "--rm", "-i", "--network", "none", "--user",
                                  "postgres", "--read-only", "--memory", "768m", "--tmpfs", "/tmp:rw,mode=1777",
                                  image, "bash", "-euc", RESTORE, "--", QUERY])
    assert restored.decode() == expected
    print("PASS encrypted platform, roles, pins, merchant journal and database restore; events|signed =", expected)


if __name__ == "__main__":
    connect()
    wait(*SERVICES)
    with tempfile.TemporaryDirectory() as work:
        verify(Path(work))
