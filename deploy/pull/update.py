"""Pull and activate only the current, successful deployment push on the demo host."""
import argparse
import fcntl
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

from github_release import GitHub
from payload import same_schema, unpack, verify_elf

HOST = "agenttrust.qifanwu.me"
STATE = Path("private/pull")
ACTIVE = Path("release")
PREVIOUS = STATE / "previous"
PENDING = STATE / "pending"
CURRENT = STATE / "current"
FAILED = STATE / "failed"
CERT = STATE / "recipient.crt"


WORKERS = ["merchant", "searchagent-a", "searchagent-b", "searchagent-c", "comparisonagent",
           "planneragent", "orderagent", "paymentagent", "scheduleragent", "bookingagent", "calendaragent"]


def preflight():
    lines = Path("private/demo/runtime.env").read_text().splitlines()
    settings = {"DEMO_HOST": HOST, "DEMO_PRIVATE": "./private/demo", "DEMO_ORIGIN": "https://" + HOST,
                "DEMO_DATABASE": "agent_trust_demo", "DEMO_CADDYFILE": "private/demo/Caddyfile.domain"}
    for name, value in settings.items():
        if [line for line in lines if line.startswith(name + "=")] != [f"{name}={value}"]:
            raise ValueError(f"Unexpected host setting: {name}")
    if not Path(settings["DEMO_CADDYFILE"]).is_file() or not ACTIVE.is_dir() or ACTIVE.is_symlink():
        raise ValueError("Expected the existing domain deployment")
    for binary in ("agent", "merchant"):
        verify_elf(ACTIVE / "bin" / binary)
    # Require a measured, healthy 14-service stack before accepting an automatic switch.
    compose = ["sudo", "-n", "docker", "compose", "--env-file", "private/demo/runtime.env",
               "-p", "agent-trust-demo", "-f", "compose.yaml"]
    ids = subprocess.check_output([*compose, "ps", "--status", "running", "-q"], text=True).split()
    required = {*WORKERS, "postgres", "api", "edge"}
    if len(ids) != len(required):
        raise RuntimeError("Expected the provisioned DIST-46 stack")
    fields = '{{index .Config.Labels "com.docker.compose.service"}} {{.State.Health.Status}}'
    states = subprocess.check_output(["sudo", "-n", "docker", "inspect", "-f", fields, *ids],
                                     text=True).splitlines()
    if len(states) != len(required) or {row.partition(" ")[0] for row in states} != required:
        raise RuntimeError("Unexpected service list in the deployment stack")
    if any(row.partition(" ")[2] != "healthy" for row in states):
        raise RuntimeError("Repair unhealthy services before activation")
    usage = sum(int(subprocess.check_output(["sudo", "-n", "docker", "exec", cid,
                                             "cat", "/sys/fs/cgroup/memory.current"])) for cid in ids)
    print("Current container memory (bytes):", usage)
    if usage >= 3072 * 1024**2:
        raise RuntimeError("Insufficient memory headroom for activation")
    subprocess.run(["openssl", "x509", "-in", CERT, "-noout", "-checkend", "86400"], check=True)


def health():
    for path in ["/", "/api/tasks"]:
        body = subprocess.check_output([
            "curl", "--noproxy", "*", "--resolve", f"{HOST}:443:127.0.0.1",
            "-fsS", "--max-time", "10", f"https://{HOST}{path}"])
        if (path == "/" and b"AgentTrust" not in body) or (path != "/" and body.strip() != b"[]"):
            raise RuntimeError("HTTPS verification failed")


def recreate(compose):
    # Drain traffic before switching protocols. Release the merchant journal lock before restarting.
    subprocess.run([*compose, "stop", "edge", "api"], check=True)
    subprocess.run([*compose, "stop", *WORKERS], check=True)
    for group in (["merchant"], WORKERS[1:], ["api", "edge"]):
        subprocess.run([*compose, "up", "-d", "--no-deps", "--force-recreate", "--wait",
                        "--wait-timeout", "150", *group], check=True)


def restart():
    recreate(["sudo", "-n", "docker", "compose", "--env-file", "private/demo/runtime.env",
              "-p", "agent-trust-demo", "-f", "compose.yaml"])
    health()


def backup():
    subprocess.run(["sudo", "-n", "bash", "./backup.sh", "demo", str(CERT.resolve())], check=True)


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
        if not reversible:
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
        candidate = unpack(github.download(item, stage), stage, Path.cwd())
        reversible = same_schema(ACTIVE, candidate)
        print("Verified", sha, "unchanged Flyway resources:", reversible)
        health()
        if check:
            return
        backup()
        if github.head() != sha or (github.candidate(sha) or {}).get("id") != item["id"]:
            print("Superseded before activation", sha)
            return
        activate(candidate, sha, reversible)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Check the host and artifact without deploying")
    args = parser.parse_args()
    os.umask(0o077)
    with (STATE / "lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        preflight()
        poll(GitHub(STATE / "token"), args.check)


if __name__ == "__main__":
    main()
