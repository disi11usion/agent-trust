"""Build or stop the isolated local Podman rehearsal."""
import argparse
from pathlib import Path
import shutil
import subprocess
import tempfile

import build
from pull.payload import migrations, unpack
from rehearsal.runtime import BASE, ENV, HOST, guard
from stack import down, up


def stage(built):
    if not built:
        print("Building local artifacts only. Run the verification suite separately.", flush=True)
        subprocess.run(["./mvnw", "-DskipTests", "package"], cwd=BASE.parent / "backend", check=True)
        for args in (["install", "--frozen-lockfile"], ["run", "build:demo"]):
            subprocess.run(["bun", *args], cwd=BASE.parent / "apps", check=True)
    build.stage()
    build.bundle()
    HOST.mkdir(parents=True, exist_ok=True, mode=0o700)
    with tempfile.TemporaryDirectory(dir=HOST) as tmp:
        new = unpack(BASE / "bundles/agent-trust-demo.tar.gz", Path(tmp), BASE)
        migrations(new)
        down()
        for name in ("Caddyfile", "init-db.sh", "prepare.sh"):
            shutil.copyfile(build.HOST_FILES / name, HOST / name)
        if not ENV.exists():
            subprocess.run(["sh", "prepare.sh", "rehearsal"], cwd=HOST, check=True)
        # Require administrator-provided contract bytes even for local container runs.
        from rehearsal.runtime import AGENTS
        import hashlib
        for name in (*AGENTS, "Calendar", "Merchant", "Orchestrator"):
            source = ENV.parent / "contracts" / (name + ".json")
            if source.is_symlink() or not source.is_file():
                raise ValueError("Missing operator-provided contract for " + name)
            contract = source.read_bytes()
            digest = hashlib.sha256(contract).hexdigest()
            approval = ENV.parent / "agents" / name / "contracts" / (digest + ".json")
            if approval.is_symlink() or not approval.is_file() or approval.read_bytes() != contract:
                raise ValueError("Missing operator approval for " + name)
        socket_dir = ENV.parent / "run"
        if socket_dir.is_symlink():
            raise RuntimeError("Unexpected socket directory")
        socket_dir.mkdir(exist_ok=True)
        socket_dir.chmod(0o755)
        trace_dir = ENV.parent / "run-trace"
        if trace_dir.is_symlink():
            raise RuntimeError("Unexpected trace gateway path")
        trace_dir.mkdir(exist_ok=True)
        trace_dir.chmod(0o755)
        active = HOST / "release"
        if active.exists():
            active.rename(Path(tmp) / "old")
        new.rename(active)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["start", "stop"])
    parser.add_argument("--built", action="store_true", help="Reuse the already built JAR and demo frontend")
    args = parser.parse_args()
    guard()
    if (HOST / "private/pull/pending").exists() and args.action == "start":
        raise RuntimeError("Inspect the interrupted rehearsal before replacing release files")
    if args.action == "stop":
        down()
        return
    stage(args.built)
    guard()
    up()
    print("Local rehearsal ready at https://localhost:8443")


if __name__ == "__main__":
    main()
