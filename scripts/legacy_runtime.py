"""Pinned historical producers for compatibility tests. Verification uses the current JVM."""
import os
import subprocess
import sys

import restart_server
from restart_server import backend, jar, request

INTERNAL = "dc7bff0ffe3c7d978fe09d917f902e800edcfda8"
EXTERNAL_57 = "e59ae3979b7adec8103edcd648885166aa2858db"


def archived(folder, revision=INTERNAL):
    path = backend / "target" / revision
    path.mkdir(exist_ok=True)
    archive = subprocess.check_output(["git", "archive", revision, folder], cwd=backend.parent)
    subprocess.run(["tar", "-x", "-C", path], input=archive, check=True)
    return path / folder


def baseline(revision=EXTERNAL_57):
    result = backend / "target" / revision / "backend/target" / jar.name
    if not result.is_file():
        subprocess.run(["./mvnw", "--batch-mode", "--no-transfer-progress", "-DskipTests", "package"],
                       cwd=archived("backend", revision), stdout=sys.stderr, check=True)
    return result


def internal():
    return baseline(INTERNAL)


def service(*args, **kwargs):
    if not kwargs.get("verify_only") and "artifact" not in kwargs:
        kwargs["artifact"] = internal()
    return restart_server.service(*args, **kwargs)


def archived_binaries(revision):
    release = backend / "target" / revision / "mock-agents/target/release"
    if not all((release / name).is_file() for name in ("agent", "orchestrator", "merchant")):
        subprocess.run(["cargo", "build", "--release", "--locked"],
                       cwd=archived("mock-agents", revision), check=True)
    return release


def use_dispatch_fixture():
    import search_fixture
    release = archived_binaries(INTERNAL)
    search_fixture.binary = release / "agent"
    return release / "merchant"


def historical_tests(old):
    # These are the packages retired with the internal writer. The two independent
    # trace tests still run in the current suite against the unchanged frozen data.
    root = old / "src/test/java/com/agenttrust"
    names = sorted(p.stem for package in ("procurement", "recovery", "runtime", "scheduling", "trace")
                   for p in (root / package).glob("*Test.java")
                   if p.stem not in {"CryptographyTest", "FrozenEvidenceTest"})
    if len(set(names)) != 43:
        raise RuntimeError("Expected all 43 internal workflow test classes")
    return names


if __name__ == "__main__":
    if sys.argv[1:] == ["--jar"]:
        print(internal())
    elif len(sys.argv) == 1:
        old = archived("backend")
        archived("mock-agents/protocol")
        env = dict(os.environ, SPRING_CONFIG_IMPORT=f"optional:file:{backend.parent}/.env[.properties]")
        subprocess.run(["./mvnw", "--batch-mode", "--no-transfer-progress",
                        "-Dtest=" + ",".join(historical_tests(old)), "test"], cwd=old, env=env, check=True)
    else:
        raise SystemExit("Usage: python3 scripts/legacy_runtime.py [--jar]")
