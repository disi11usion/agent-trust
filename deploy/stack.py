"""Shared Podman lifecycle."""
from concurrent.futures import ThreadPoolExecutor
import json
import sys
from string import Template

from rehearsal.runtime import (AGENTS, BASE, CHECKOUT, DEMO, HOST, LABEL, OWNER, PROJECT, SERVICES, VOLUME,
                              WORKERS, output, owned, pod, run, settings, wait)

IDENTITIES = {role.lower(): (role, port) for role, port in AGENTS.items()}
NETWORKS = {
    "postgres": ["data"], "merchant": ["audit", "quote0", "quote1", "quote2"],
    "api": ["api", "data", "audit", *WORKERS], "edge": ["api", "edge"],
    **{service: [service] for service in WORKERS}
}
for index, suffix in enumerate("abc"):
    NETWORKS["searchagent-" + suffix].append("quote" + str(index))
if DEMO:
    del NETWORKS["edge"]
    NETWORKS["api"].remove("api")
LINKS = sorted({net for nets in NETWORKS.values() for net in nets})


def manifest(service, config):
    template = "agent" if service in IDENTITIES else service
    role, port = IDENTITIES.get(service, ("", 0))
    spec = Template((BASE / "podman" / (template + ".yaml")).read_text())
    # No rendered file or command-line credentials. Only the DB and API templates reference passwords.
    mount = '        - {name: socket, mountPath: /gateway, readOnly: false}'
    # Exercise the same socket on Linux CI. macOS VM file sharing cannot export Unix sockets.
    socket = DEMO or sys.platform == "linux"
    socket_dir = "/srv/agent-trust/run" if DEMO else str(HOST / "private/rehearsal/run")
    volume = "    - name: socket\n      hostPath: {path: " + json.dumps(socket_dir) + "}"
    return spec.substitute(config, LISTEN="127.0.0.1" if DEMO else "api-inlet", HOST_CADDY=str(socket).lower(),
                           SOCKET_MOUNT=mount if socket else "", SOCKET_VOLUME=volume if socket else "",
                           POD=pod(service), OWNER=CHECKOUT, LABEL=LABEL, PROFILE="demo" if DEMO else "rehearsal",
                           ROOT=json.dumps(str(HOST), ensure_ascii=False)[1:-1], VOLUME=VOLUME,
                           UID=config["DEMO_UID"], GID=config["DEMO_GID"], ROLE=role, PORT=port)


def play(service, config):
    args = ["kube", "play", "--quiet"]
    if service != "postgres":
        args += ["--userns", f"keep-id:uid={config['DEMO_UID']},gid={config['DEMO_GID']}"]
    for network in NETWORKS[service]:
        alias = service + (",alias=api-inlet" if service == network == "api" else "")
        args += ["--network", f"{PROJECT}_{network}:alias={alias}"]
    run(*args, "-", input=manifest(service, config), text=True)


def launch(services):
    config = settings()
    for group in (("postgres", "merchant"), WORKERS, ("api",), ("edge",)):
        selected = [service for service in group if service in services]
        for service in selected:
            play(service, config)
        if selected:
            wait(*selected)


def remove(services):
    existing = set(owned("pod"))
    for group, timeout in [(("edge", "api"), 45), (WORKERS, 3), (("merchant",), 3), (("postgres",), 30)]:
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
