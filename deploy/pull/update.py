"""Pull and activate only the current, successful deployment push on the demo host."""
import json
from pathlib import Path
import shutil
import subprocess
import tempfile

import stack
from rehearsal import runtime as engine
from snapshot import publish, quiesce, resume
from github_release import GitHub
from payload import BINARIES, migrations, same_schema, unpack, verify_elf

HOST = engine.DOMAIN
STATE = Path("private/pull")
ACTIVE = Path("release")
PREVIOUS = STATE / "previous"
PENDING = STATE / "pending"
CURRENT = STATE / "current"
FAILED = STATE / "failed"
CERT = STATE / "recipient.crt"


WORKERS = [service for service in engine.BUSINESS if service not in {"api", "postgres"}]


def preflight():
    if not engine.DEMO or not ACTIVE.is_dir() or ACTIVE.is_symlink():
        raise ValueError("Expected installed demo")
    engine.settings()
    if sorted(engine.owned("network")) != sorted(engine.PROJECT + "_" + n for n in stack.LINKS):
        raise RuntimeError("Unexpected project networks")
    for binary in BINARIES:
        verify_elf(Path(binary))
    if sorted(engine.owned("pod")) != sorted(map(engine.pod, engine.SERVICES)):
        raise RuntimeError("Unexpected service list")
    engine.wait(*engine.SERVICES)
    usage = sum(int(engine.output("exec", engine.container(service), "cat", "/sys/fs/cgroup/memory.current"))
                for service in engine.SERVICES)
    ids = [engine.infra(service) for service in engine.SERVICES]
    rows = [json.loads(line) for line in engine.output("stats", "--no-stream", "--format", "{{json .}}", *ids).splitlines()]
    if len(rows) != len(ids) or {r["ContainerID"] for r in rows} != set(ids):
        raise RuntimeError("Incomplete infra measurement")
    usage += sum(row["MemUsage"] for row in rows)
    print("Pod memory (bytes):", usage)
    if usage >= 3072 * 1024**2:
        raise RuntimeError("Insufficient memory headroom for activation")
    subprocess.run(["openssl", "x509", "-in", CERT, "-noout", "-checkend", "86400"], check=True)


def health():
    for host, path in [(HOST, "/"), (engine.TRACE_DOMAIN, "/"), (HOST, "/api/tasks"),
                       (HOST, "/api/agents"), (engine.TRACE_DOMAIN, "/trace-api/agents")]:
        body = subprocess.check_output([
            "curl", "--noproxy", "*", "--resolve", host + ":443:127.0.0.1", "-H", "CF-Connecting-IP: 192.0.2.1",
            "-fsS", "--retry", "3", "--retry-connrefused", "--max-time", "10", "https://" + host + path])
        # Anonymous /api/tasks can be answered locally. Each app must exercise its own query token.
        if path.endswith("/agents"):
            agents = json.loads(body)
            if not isinstance(agents, list) or not agents or not all(
                    isinstance(a, dict) and a.get("agentId") for a in agents):
                raise RuntimeError("Platform query verification failed: " + path)
            continue
        page = path != "/api/tasks"
        app = "business" if host == HOST else "trace"
        if page and (b"AgentTrust" not in body or body != (ACTIVE / app / "dist/index.html").read_bytes()):
            raise RuntimeError("Origin homepage does not match active release")
        if not page and body.strip() != b"[]":
            raise RuntimeError("Origin verification failed")


def restart():
    stack.recreate()
    health()


def backup():
    # Keep writers drained until the caller finishes the switch or aborts.
    quiesce()
    publish(engine.ENV.parent, engine.container("postgres"), CERT)


def activate(candidate, sha, reversible):
    # A crash leaves a persistent interlock. Never overwrite the last known good files on retry.
    if PENDING.exists():
        raise RuntimeError("Interrupted deployment")
    if PREVIOUS.exists():
        shutil.rmtree(PREVIOUS)
    PENDING.write_text(sha + "\n")
    ACTIVE.rename(PREVIOUS)
    try:
        candidate.rename(ACTIVE)
    except OSError:
        PREVIOUS.rename(ACTIVE)
        PENDING.unlink()
        raise
    try:
        restart()
    except Exception:
        if not reversible or not same_schema(PREVIOUS, ACTIVE):
            raise RuntimeError("Migration may have started. Inspect pending state before recovery.")
        ACTIVE.rename(candidate)
        PREVIOUS.rename(ACTIVE)
        restart()
        PENDING.replace(FAILED)
        raise RuntimeError("Restored previous release. Rejecting this SHA until reviewed.")
    PENDING.replace(CURRENT)
    FAILED.unlink(missing_ok=True)
    print("Deployed", sha)


def poll(github, check=False):
    if PENDING.exists():
        raise RuntimeError("Interrupted deployment. Inspect private/pull/pending and database first.")
    sha = github.head()
    if CURRENT.exists() and CURRENT.read_text().strip() == sha:
        print("Already deployed", sha)
        return
    if FAILED.exists() and FAILED.read_text().strip() == sha:
        raise RuntimeError("This SHA failed verification and was rolled back")
    item = github.candidate(sha)
    if item is None:
        print("No successful deployment push for", sha)
        return
    if shutil.disk_usage(STATE).free < 1024 ** 3:
        raise RuntimeError("Less than 1 GiB free")
    with tempfile.TemporaryDirectory(dir=STATE) as tmp:
        stage = Path(tmp)
        candidate = unpack(github.download(item, stage), stage, engine.BASE)
        reversible = same_schema(ACTIVE, candidate)
        print("Verified", sha, "unchanged Flyway resources:", reversible)
        health()
        if check:
            return
        try:
            backup()
            if github.head() != sha or (github.candidate(sha) or {}).get("id") != item["id"]:
                print("Superseded before activation", sha)
                return
            activate(candidate, sha, reversible)
        finally:
            if not PENDING.exists() and not (CURRENT.exists() and CURRENT.read_text().strip() == sha):
                resume()
