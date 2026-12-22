"""Build or stop the isolated local Podman rehearsal."""
import argparse
from pathlib import Path
import shutil
import subprocess
import tempfile

from podman_run import down, up
from rehearsal_engine import BASE, ENV, HOST, guard
from pull.payload import CONTROL, SCRIPTS, migrations, unpack


def stage(built):
    if not built:
        print("Building local artifacts only. Run the verification suite separately.", flush=True)
        subprocess.run(["./mvnw", "-DskipTests", "package"], cwd=BASE.parent / "backend", check=True)
        for args in (["install", "--frozen-lockfile"], ["run", "build:demo"]):
            subprocess.run(["bun", *args], cwd=BASE.parent / "frontend", check=True)
    subprocess.run(["sh", "package.sh"], cwd=BASE, check=True)
    subprocess.run(["python3", "-B", "bundle.py"], cwd=BASE, check=True)
    HOST.mkdir(parents=True, exist_ok=True, mode=0o700)
    with tempfile.TemporaryDirectory(dir=HOST) as tmp:
        new = unpack(BASE / "bundles/agent-trust-demo.tar.gz", Path(tmp), BASE)
        migrations(new)
        down()
        for name in CONTROL | SCRIPTS:
            shutil.copyfile(BASE / name, HOST / name)
        if not ENV.exists():
            subprocess.run(["sh", "prepare.sh", "rehearsal"], cwd=HOST, check=True)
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
