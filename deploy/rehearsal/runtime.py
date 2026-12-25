"""Native rootless Podman lifecycle. Never select a remote endpoint or delete a volume."""
import hashlib
import json
import os
import re
from pathlib import Path
import subprocess
import sys
import time

BASE = Path(__file__).resolve().parents[1]
VERSION = "6.2.1"
DEMO = False
DOMAIN = "agenttrust.qifanwu.me"
TRACE_DOMAIN = "agenttrust-trace.qifanwu.me"
HOST = BASE / "private/evid77"
ENV = HOST / "private/rehearsal/runtime.env"
PROJECT = "agent-trust-evid77"
VOLUME = PROJECT + "_pgdata"
LABEL = "io.agenttrust.rehearsal"
CHECKOUT = hashlib.sha256(str(HOST).encode()).hexdigest()[:32]
OWNER = f"{LABEL}={CHECKOUT}"
AGENTS = {
    "SearchAgent-A": 19081, "SearchAgent-B": 19082, "SearchAgent-C": 19083,
    "ComparisonAgent": 19086, "PlannerAgent": 19087, "OrderAgent": 19088, "PaymentAgent": 19089,
    "SchedulerAgent": 19090, "BookingAgent": 19091, "CalendarAgent": 19092,
}
WORKERS = tuple(role.lower() for role in AGENTS)
BUSINESS = ("postgres", "merchant", "calendar", *WORKERS, "api", "orchestrator", "business", "trace")
SERVICES = (*BUSINESS, "edge")


def select_demo():
    # Select once before importing orchestration.
    global SERVICES, DEMO, HOST, ENV, PROJECT, VOLUME, LABEL, CHECKOUT, OWNER
    if "stack" in sys.modules or BASE != Path.home() / "agent-trust/control" or sys.platform != "linux":
        raise RuntimeError("Expected installed Linux service")
    DEMO = True
    SERVICES = BUSINESS
    HOST = BASE.parent
    ENV = HOST / "private/demo/runtime.env"
    PROJECT = "agent-trust-demo"
    VOLUME = PROJECT + "_pgdata"
    LABEL = "io.agenttrust.demo"
    CHECKOUT = hashlib.sha256(str(HOST).encode()).hexdigest()[:32]
    OWNER = f"{LABEL}={CHECKOUT}"


def output(*args):
    return subprocess.check_output(["podman", *args], text=True).strip()


def run(*args, **kwargs):
    subprocess.run(["podman", *args], stdout=subprocess.DEVNULL, check=True, **kwargs)


def pod(service):
    if service not in SERVICES:
        raise ValueError("Unknown service")
    return f"{PROJECT}-{service}"


def name(service):
    return pod(service) + "-app"


def container(service):
    result = output("inspect", "--type", "container", "--format",
                    '{{.Id}} {{index .Config.Labels "%s"}}' % LABEL, name(service))
    identity, _, owner = result.partition(" ")
    if owner != CHECKOUT:
        raise RuntimeError("Unexpected container owner")
    return identity


def infra(service):
    # Networking and published ports belong to the pod's infrastructure container.
    info = output("pod", "inspect", "--format",
                  '{{.InfraContainerID}} {{len .Containers}} {{index .Labels "%s"}}' % LABEL,
                  pod(service))
    identity, count, owner = info.split()
    if owner != CHECKOUT or count != "2":
        raise RuntimeError("Unexpected rehearsal pod")
    return identity


def settings():
    values = {}
    for line in ENV.read_text().splitlines():
        key, sep, value = line.partition("=")
        if not sep or key in values or not key.startswith("DEMO_"):
            raise RuntimeError("Invalid rehearsal configuration")
        values[key] = value
    required = dict(DEMO_DATABASE="agent_trust_test", DEMO_BIND="127.0.0.1", DEMO_HOST="localhost",
                    DEMO_TRACE_HOST="trace.localhost", DEMO_TRACE_ORIGIN="https://trace.localhost:8443",
                    DEMO_ORIGIN="https://localhost:8443", DEMO_HTTP="8088", DEMO_HTTPS="8443",
                    DEMO_PRIVATE="./private/rehearsal", DEMO_KEYS="./private/rehearsal/keys",
                    DEMO_UID=str(os.getuid()), DEMO_GID=str(os.getgid()))
    if DEMO:
        required.update(DEMO_DATABASE="agent_trust_demo", DEMO_HOST=DOMAIN,
                        DEMO_TRACE_HOST=TRACE_DOMAIN, DEMO_TRACE_ORIGIN="https://" + TRACE_DOMAIN, DEMO_ORIGIN="https://" + DOMAIN,
                        DEMO_PRIVATE="./private/demo", DEMO_KEYS="./private/demo/keys")
        del required["DEMO_HTTPS"], required["DEMO_HTTP"], required["DEMO_BIND"]
    passwords = {"DEMO_ADMIN_PASSWORD", "DEMO_PASSWORD"}
    if not required.items() <= values.items() or values.keys() != required.keys() | passwords:
        raise RuntimeError("Unexpected rehearsal configuration")
    if not all(re.fullmatch("[a-f0-9]{64}", values[k]) for k in passwords):
        raise RuntimeError("Invalid local database configuration")
    return values


def configure():
    if os.getenv("CONTAINER_CONNECTION") or (os.getenv("CONTAINER_HOST") and
                                              not os.environ["CONTAINER_HOST"].startswith("unix://")):
        raise RuntimeError("Remote connections are not allowed")
    if sys.platform == "darwin":
        machine = json.loads(output("machine", "inspect"))[0]
        if machine["State"] != "running" or machine["Rootful"]:
            raise RuntimeError("Start a rootless Podman Machine with podman machine start")
        path = Path(machine["ConnectionInfo"]["PodmanSocket"]["Path"])
        if not path.is_absolute() or not path.is_socket() or path.stat().st_uid != os.getuid():
            raise RuntimeError("Expected this user's local Podman socket")
        os.environ["CONTAINER_HOST"] = "unix://" + str(path)
    else:
        os.environ["CONTAINER_REMOTE"] = "false"
        os.environ.pop("CONTAINER_HOST", None)
    if output("--version") != "podman version " + VERSION or output("info", "--format", "{{.Version.Version}}") != VERSION:
        raise RuntimeError("Expected Podman client and engine " + VERSION)
    if output("info", "--format", "{{.Host.Security.Rootless}}") != "true":
        raise RuntimeError("Rootless Podman required")


def owned(kind):
    commands = {"container": (["ps", "-a"], "{{.Names}}"), "pod": (["pod", "ps"], "{{.Name}}"),
                "network": (["network", "ls"], "{{.Name}}")}
    command, field = commands[kind]
    return output(*command, "--filter", "label=" + OWNER, "--format", field).splitlines()


def guard():
    if os.getuid() == 0 or os.getgid() == 0:
        raise RuntimeError("Use an unprivileged rehearsal account")
    if not __debug__:
        raise RuntimeError("Run without Python optimization")
    configure()
    if any(p.is_symlink() for p in (HOST.parent, HOST, HOST / "private", ENV.parent, ENV)):
        raise RuntimeError("Expected an isolated checkout directory")
    if ENV.exists():
        settings()
    elif owned("container") or output("volume", "ls", "-q", "--filter", "name=^" + VOLUME + "$"):
        raise RuntimeError("Restore the original configuration before reusing project data")


def probe(service):
    # The static Linux build has no systemd health timer. Execute the manifest probe directly.
    result = subprocess.run(["podman", "healthcheck", "run", container(service)],
                            stdout=subprocess.DEVNULL, timeout=15)
    return result.returncode == 0


def wait(*services):
    deadline = time.monotonic() + 150
    while True:
        fresh = all([probe(s) for s in services]) if sys.platform == "linux" else True
        states = output("inspect", "--format", "{{.Name}} {{.State.Status}} {{.State.Health.Status}}",
                        *map(name, services)).splitlines()
        # A restarted VM container can still advertise its last healthy result.
        # Do not release callers before this JVM has actually opened its listener.
        if sys.platform == "darwin" and "api" in services:
            fresh = subprocess.run(["podman","exec",container("api"),"sh","-c",
                "wget -qO- http://127.0.0.1:8080/actuator/health | grep -q UP"],
                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,timeout=10).returncode == 0
        if fresh and len(states) == len(services) and all(s.endswith(" running healthy") for s in states):
            return
        if time.monotonic() > deadline or any(" exited " in s for s in states):
            raise RuntimeError("Readiness failed: " + ", ".join(states))
        time.sleep(3)


def stop(*services):
    ids = [container(s) for s in services]
    run("stop", "--time", "45" if "api" in services else "3", *ids)


def start(*services):
    run("start", *map(container, services))
    wait(*services)
