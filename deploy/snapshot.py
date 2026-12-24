"""Capture a consistent database, identities, executor ledgers and replay markers."""
from datetime import datetime, timezone
import hashlib
from pathlib import Path
import subprocess
import tempfile

from rehearsal import runtime as engine

ARCHIVES = {
    "signing": ("keys", "roles", "pins", "contracts", "agents", "executors.json", "reader", "calendar-reader", "runtime.env", "client", "business.pk8", "query"),
    "merchant": ("journal",),
    "calendar": ("calendar",),
    "spent": ("spent",),
}


def writer_groups():
    # Stop admission first. Bring the evidence endpoint back before executors retry receipts.
    groups = [("business","trace"), ("orchestrator",), ("merchant", "calendar"), ("api",)]
    if not engine.DEMO:
        groups.insert(0, ("edge",))
    return groups


def quiesce():
    for group in writer_groups():
        engine.stop(*group)


def resume():
    # A failed stop can leave some members of a group running.
    for group in reversed(writer_groups()):
        stopped = [s for s in group if engine.output("inspect", "-f", "{{.State.Running}}",
                                                     engine.container(s)) != "true"]
        if stopped:
            engine.start(*stopped)


def pipe(source, destination):
    with subprocess.Popen(source, stdout=subprocess.PIPE) as producer:
        try:
            result = subprocess.check_output(destination, stdin=producer.stdout)
        finally:
            producer.stdout.close()
        if producer.wait():
            raise subprocess.CalledProcessError(producer.returncode, source)
        return result.strip()


def snapshot(data, database, container, cert, destination):
    if database not in {"agent_trust_demo", "agent_trust_test"}:
        raise ValueError("Unexpected database")
    for directory in ("journal", "calendar"):
        ledger = data / directory / "executions.jsonl"
        if ledger.parent.is_symlink() or ledger.is_symlink() or not ledger.is_file():
            raise RuntimeError(f"Missing or invalid {directory} execution ledger")
    if (data / "spent").is_symlink() or not (data / "spent").is_dir():
        raise RuntimeError("Missing or invalid spent directory")
    commands = {
        "database": ["podman", "exec", container, "pg_dump", "-U", "demo_app", "-d", database,
                     "-Fc", "--no-owner", "--no-acl"],
        **{part: ["tar", "-C", data, "-cf", "-", *paths] for part, paths in ARCHIVES.items()},
    }
    sums = []
    for part, command in commands.items():
        target = destination / (part + ".cms")
        pipe(command, ["openssl", "cms", "-encrypt", "-binary", "-aes-256-gcm",
                       "-outform", "DER", "-out", target, cert])
        subprocess.run(["openssl", "cms", "-cmsout", "-inform", "DER", "-in", target, "-noout"], check=True)
        with target.open("rb") as stream:
            sums.append(hashlib.file_digest(stream, "sha256").hexdigest() + "  " + target.name)
    (destination / "SHA256SUMS").write_text("\n".join(sums) + "\n")
    subprocess.run(["sha256sum", "-c", "SHA256SUMS"], cwd=destination, check=True)


def publish(data, container, cert):
    root = data / "backups"
    root.mkdir(mode=0o700, exist_ok=True)
    if root.is_symlink():
        raise RuntimeError("Unexpected backup directory")
    with tempfile.TemporaryDirectory(dir=root) as tmp:
        stage = Path(tmp)
        snapshot(data, "agent_trust_demo", container, cert, stage)
        final = root / (datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ-") + stage.name)
        stage.rename(final)
        print("Created encrypted backup", final)
        return final
