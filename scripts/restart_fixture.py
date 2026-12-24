"""Isolated schema and temporary signing keys for the restart regression."""
from contextlib import contextmanager
import os
from pathlib import Path
import subprocess
import uuid


@contextmanager
def migration_schema():
    schema = "isolated_" + uuid.uuid4().hex
    psql = ["psql", "-X", "-v", "ON_ERROR_STOP=1", "-h", str(Path("../.local").resolve()),
            "-p", os.getenv("AGENT_TRUST_DB_PORT", "55432"), "-U", "agent_trust", "-d", "agent_trust_test", "-c"]
    subprocess.run(psql + [f"CREATE SCHEMA {schema}"], check=True)
    try:
        yield "?currentSchema=" + schema
    finally:
        subprocess.run(psql + [f"DROP SCHEMA {schema} CASCADE"], check=True)
