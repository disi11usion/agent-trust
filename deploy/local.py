"""Build or stop only this checkout's isolated Docker Desktop / local Linux rehearsal."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

from pull.payload import CONTROL, SCRIPTS, migrations, unpack

BASE = Path(__file__).resolve().parent
HOST = BASE / "private/dist46"
PROJECT = "agent-trust-dist46"
ENV = "private/rehearsal/runtime.env"
COMPOSE = ["docker", "compose", "--env-file", ENV, "-p", PROJECT, "-f", "compose.yaml"]


def output(*args):
    return subprocess.check_output(args, text=True).strip()


def guard():
    # Reject remote contexts and inherited Compose overrides, including alternate env files.
    if os.getenv("DOCKER_HOST") and not os.environ["DOCKER_HOST"].startswith("unix://"):
        raise RuntimeError("Local Unix Docker socket required")
    endpoint = output("docker", "context", "inspect", "--format", "{{.Endpoints.docker.Host}}")
    if not endpoint.startswith("unix://"):
        raise RuntimeError("Select a local Docker context")
    for name in list(os.environ):
        if name.startswith(("COMPOSE_", "DEMO_")):
            del os.environ[name]
    if HOST.is_symlink() or HOST.parent.is_symlink():
        raise RuntimeError("Expected an isolated checkout directory")
    paths = output("docker", "ps", "-a", "--filter", "label=com.docker.compose.project=" + PROJECT,
                   "--format", '{{.Label "com.docker.compose.project.working_dir"}}')
    if any(path != str(HOST) for path in paths.splitlines()):
        raise RuntimeError("Another checkout owns the rehearsal project")
    if not (HOST / ENV).is_file() and (paths or output("docker", "volume", "ls", "-q", "--filter",
                                                        "label=com.docker.compose.project=" + PROJECT)):
        raise RuntimeError("Existing project data needs its original local configuration")
    if (HOST / ENV).is_file():
        lines = (HOST / ENV).read_text().splitlines()
        for name, value in {"DEMO_DATABASE": "agent_trust_test", "DEMO_BIND": "127.0.0.1",
                            "DEMO_HOST": "localhost", "DEMO_ORIGIN": "https://localhost:8443",
                            "DEMO_PRIVATE": "./private/rehearsal", "DEMO_KEYS": "./private/rehearsal/keys"}.items():
            if [line for line in lines if line.startswith(name + "=")] != [f"{name}={value}"]:
                raise RuntimeError("Unexpected rehearsal configuration: " + name)


def compose(*args):
    subprocess.run([*COMPOSE, *args], cwd=HOST, check=True)


def stage(built):
    if not built:
        print("Building local artifacts only. Run the verification suite separately.", flush=True)
        subprocess.run(["./mvnw", "-DskipTests", "package"], cwd=BASE.parent / "backend", check=True)
        for args in (["install", "--frozen-lockfile"], ["run", "build:demo"]):
            subprocess.run(["bun", *args], cwd=BASE.parent / "frontend", check=True)
    subprocess.run(["sh", "package.sh"], cwd=BASE, check=True)
    subprocess.run(["python3", "-B", "bundle.py"], cwd=BASE, check=True)
    HOST.mkdir(parents=True, exist_ok=True, mode=0o700)
    if (HOST / ENV).exists() and subprocess.check_output([*COMPOSE, "ps", "-aq"], cwd=HOST).strip():
        compose("down")
    for name in CONTROL | SCRIPTS:
        shutil.copyfile(BASE / name, HOST / name)
    if not (HOST / ENV).exists():
        subprocess.run(["sh", "prepare.sh", "rehearsal"], cwd=HOST, check=True)
    with tempfile.TemporaryDirectory(dir=HOST) as tmp:
        new = unpack(BASE / "bundles/agent-trust-demo.tar.gz", Path(tmp), HOST)
        migrations(new)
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
        if (HOST / ENV).exists():
            compose("down")
        return
    stage(args.built)
    guard()
    compose("config", "--quiet")
    compose("up", "-d", "--wait", "--wait-timeout", "180")
    print("Local rehearsal ready at https://localhost:8443")


if __name__ == "__main__":
    main()
