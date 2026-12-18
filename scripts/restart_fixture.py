"""Isolated schema and temporary signing keys for the restart regression."""
from contextlib import contextmanager
import os
from pathlib import Path
import subprocess
import uuid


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


def generate_keys(keys):
    # Every JVM sees the same test identity. The verifier receives only a copy of the public key.
    private = keys + "/platform.pk8"
    subprocess.run(["openssl", "genpkey", "-algorithm", "ED25519", "-outform", "DER", "-out", private], check=True)
    subprocess.run(["openssl", "pkey", "-inform", "DER", "-in", private,
                    "-pubout", "-outform", "DER", "-out", keys + "/platform.pub"], check=True)


def public_keys(keys):
    public = Path(keys) / "verify"
    public.mkdir()
    (public / "platform.pub").write_bytes((Path(keys) / "platform.pub").read_bytes())
    return public
