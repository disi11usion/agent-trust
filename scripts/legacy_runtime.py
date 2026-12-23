"""Historical internal producers only. Read-only JVMs always use the new artifact."""
import os
from pathlib import Path
import shutil
import subprocess

import restart_server
from legacy57 import internal, INTERNAL
from restart_server import backend, jar, request


def service(*args, **kwargs):
    if not kwargs.get("verify_only") and "artifact" not in kwargs:
        kwargs["artifact"] = internal()
    return restart_server.service(*args, **kwargs)


def archived(folder):
    path = backend / "target" / INTERNAL
    path.mkdir(exist_ok=True)
    archive = subprocess.check_output(["git", "archive", INTERNAL, folder], cwd=backend.parent)
    subprocess.run(["tar", "-x", "-C", path], input=archive, check=True)
    return path / folder


def use_dispatch_fixture():
    # The old dispatch tests need a matching producer; never enable dispatch in the application.
    import search_fixture
    root = backend / "target" / INTERNAL / "mock-agents"
    binary = root / "target/release/agent"
    if not binary.is_file():
        subprocess.run(["cargo", "build", "--release", "--locked"], cwd=archived("mock-agents"), check=True)
    search_fixture.binary = binary


if __name__ == "__main__":
    # Run historical tests whose Java entry points and side effects were intentionally removed.
    old = archived("backend")
    archived("mock-agents/protocol")
    tests = backend / "src/legacy-test/java"
    shutil.copytree(tests, old / "src/test/java", dirs_exist_ok=True)
    names = sorted(p.stem for p in tests.rglob("*Test.java"))
    env = dict(os.environ, SPRING_CONFIG_IMPORT=f"optional:file:{backend.parent}/.env[.properties]")
    subprocess.run(["./mvnw", "--batch-mode", "--no-transfer-progress", "-Dtest=" + ",".join(names), "test"],
                   cwd=old, env=env, check=True)
