"""Publish an encrypted snapshot only after all three streams are complete."""
from datetime import datetime, timezone
import hashlib
from pathlib import Path
import subprocess
import tempfile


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
    commands = {
        "database": ["podman", "exec", container, "pg_dump", "-U", "demo_app", "-d", database,
                     "-Fc", "--no-owner", "--no-acl"],
        "signing": ["tar", "-C", data, "-cf", "-", "keys", "roles", "pins", "reader", "runtime.env"],
        "merchant": ["tar", "-C", data, "-cf", "-", "journal"],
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
