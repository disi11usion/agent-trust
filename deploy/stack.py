"""Shared Podman lifecycle."""
from concurrent.futures import ThreadPoolExecutor
import json
import sys
from string import Template

from rehearsal.runtime import (AGENTS, BASE, CHECKOUT, DEMO, HOST, LABEL, OWNER, PROJECT, SERVICES, VOLUME,
                              WORKERS, output, owned, pod, run, settings, wait)

IDENTITIES = {role.lower(): (role, port) for role, port in AGENTS.items()}
EXECUTORS = {"merchant": ("Merchant", 19084), "calendar": ("Calendar", 19097)}
PEERS = (*WORKERS, *EXECUTORS)
# No shared worker LAN. Each internal link joins exactly two pods.
NETWORKS = {"postgres": ["data"], "api": ["data", "intake"], "orchestrator": ["intake"]}
for peer in PEERS:
    intake = {"merchant": "audit", "calendar": "calendar-audit"}.get(peer, peer)
    link = "invoke-" + peer
    NETWORKS["api"].append(intake)
    NETWORKS["orchestrator"].append(link)
    NETWORKS[peer] = [intake, link]
for index, suffix in enumerate("abc"):
    for peer in ("merchant", "searchagent-" + suffix):
        NETWORKS[peer].append("quote" + str(index))
NETWORKS["api"].extend(["business-query", "trace-query"])
NETWORKS["orchestrator"].append("run")
NETWORKS["business"] = ["business-query", "run"]
NETWORKS["trace"] = ["trace-query"]
if not DEMO:
    NETWORKS["edge"] = ["web", "reports", "edge"]
    NETWORKS["business"].append("web")
    NETWORKS["trace"].append("reports")
LINKS = sorted({net for nets in NETWORKS.values() for net in nets})


def manifest(service, config):
    template = "agent" if service in IDENTITIES else service
    if service in EXECUTORS:
        template = "merchant"
    role, port = IDENTITIES.get(service, EXECUTORS.get(service, ("Orchestrator", 19101)))
    spec = Template((BASE / "podman" / (template + ".yaml")).read_text())
    # No rendered file or command-line credentials. Only the DB and API templates reference passwords.
    mount = '        - {name: socket, mountPath: /gateway, readOnly: false}'
    # Exercise the same socket on Linux CI. macOS VM file sharing cannot export Unix sockets.
    socket = service in ("business","trace") and (DEMO or sys.platform == "linux")
    directory = "run-trace" if service == "trace" else "run"
    socket_dir = "/srv/agent-trust/" + directory if DEMO else str(HOST / "private/rehearsal" / directory)
    volume = "    - name: socket\n      hostPath: {path: " + json.dumps(socket_dir) + "}"
    unix = f"/gateway/{service}.sock"
    binding = f'        - {{name: APP_SOCKET, value: "{unix}"}}' if socket else ""
    if socket and not DEMO:
        binding += '\n        - {name: ALSO_TCP, value: "1"}'
    probe = "wget -qO- http://127.0.0.1:8080/healthz | grep -qx ok"
    if DEMO:
        probe = f"""bun -e 'if (!(await fetch("http://localhost/healthz",{{unix:"{unix}"}})).ok) process.exit(1)'"""
    return spec.substitute(config, APP_BIND=binding, APP_PROBE=json.dumps(probe),
                           READER="calendar-reader" if service == "calendar" else "reader",
                           LEDGER="calendar" if service == "calendar" else "journal",
                           SOCKET_MOUNT=mount if socket else "", SOCKET_VOLUME=volume if socket else "",
                           POD=pod(service), OWNER=CHECKOUT, LABEL=LABEL, PROFILE="demo" if DEMO else "rehearsal",
                           ROOT=json.dumps(str(HOST), ensure_ascii=False)[1:-1], VOLUME=VOLUME,
                           UID=config["DEMO_UID"], GID=config["DEMO_GID"], ROLE=role, PORT=port)


def play(service, config):
    args = ["kube", "play", "--quiet"]
    if service != "postgres":
        args += ["--userns", f"keep-id:uid={config['DEMO_UID']},gid={config['DEMO_GID']}"]
    for network in NETWORKS[service]:
        alias = service
        if service == "orchestrator" and network == "run":
            alias += ",alias=run-inlet"
        args += ["--network", f"{PROJECT}_{network}:alias={alias}"]
    run(*args, "-", input=manifest(service, config), text=True)


def launch(services):
    config = settings()
    for group in (("postgres",), ("api",), PEERS, ("orchestrator",), ("business","trace"), ("edge",)):
        selected = [service for service in group if service in services]
        for service in selected:
            play(service, config)
        if selected:
            wait(*selected)


def remove(services):
    existing = set(owned("pod"))
    for group, timeout in [(("edge",), 5), (("business","trace"), 5), (("orchestrator",), 5), (PEERS, 5), (("api",), 45), (("postgres",), 30)]:
        targets = [pod(s) for s in group if s in services and pod(s) in existing]
        if targets:
            with ThreadPoolExecutor(max_workers=5) as workers:
                list(workers.map(lambda target: run("pod", "stop", "--time", str(timeout), target), targets))
            run("pod", "rm", *targets)


def down():
    remove(SERVICES)
    networks = owned("network")
    if networks:
        run("network", "rm", *networks)
    if owned("pod") or owned("container") or owned("network"):
        raise RuntimeError("Rehearsal cleanup incomplete")


def up():
    if not output("volume", "ls", "-q", "--filter", "name=^" + VOLUME + "$"):
        run("volume", "create", "--uid", "999", "--gid", "999", "--label", OWNER, VOLUME)
    else:
        labels = json.loads(output("volume", "inspect", "--format", "{{json .Labels}}", VOLUME)) or {}
        legacy = (not DEMO and LABEL not in labels and labels.get("com.docker.compose.project") == PROJECT
                  and labels.get("com.docker.compose.volume") == "pgdata")
        if labels.get(LABEL) != CHECKOUT and not legacy:
            raise RuntimeError("Unexpected database volume")
    for net in LINKS:
        flags = ["--internal"] if net != "edge" else []
        run("network", "create", "--label", OWNER, *flags, PROJECT + "_" + net)
    launch(SERVICES)


def recreate():
    remove(SERVICES[1:])
    launch(SERVICES[1:])
