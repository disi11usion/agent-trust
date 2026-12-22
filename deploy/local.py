"""Build or stop the isolated local Podman rehearsal."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import json
from string import Template
from pathlib import Path
import shutil
import subprocess
import tempfile

import build
from pull.payload import CONTROL, SCRIPTS, migrations, unpack
from rehearsal.runtime import (AGENTS, BASE, CHECKOUT, ENV, HOST, LABEL, OWNER, PROJECT, SERVICES, VOLUME,
                              WORKERS, guard, output, owned, pod, run, settings, wait)

IDENTITIES = {role.lower(): (role, port) for role, port in AGENTS.items()}
NETWORKS = {
    "postgres": ["data"], "merchant": ["audit", "quote0", "quote1", "quote2"],
    "api": ["api", "data", "audit", *WORKERS], "edge": ["api", "edge"],
    **{service: [service] for service in WORKERS}
}
for index, suffix in enumerate("abc"):
    NETWORKS["searchagent-" + suffix].append("quote" + str(index))
LINKS = sorted({net for nets in NETWORKS.values() for net in nets})


def manifest(service, config):
    template = "agent" if service in IDENTITIES else service
    role, port = IDENTITIES.get(service, ("", 0))
    spec = Template((BASE / "podman" / (template + ".yaml")).read_text())
    # No rendered file or command-line credentials. Only the DB and API templates reference passwords.
    return spec.substitute(config, POD=pod(service), OWNER=CHECKOUT,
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
        # A previously initialized local volume may predate checkout labels.
        legacy = LABEL not in labels and labels.get("com.docker.compose.project") == PROJECT
        if labels.get(LABEL) != CHECKOUT and not legacy:
            raise RuntimeError("Unexpected database volume")
    for net in LINKS:
        flags = ["--internal"] if net != "edge" else []
        run("network", "create", "--label", OWNER, *flags, PROJECT + "_" + net)
    launch(SERVICES)


def recreate():
    remove(SERVICES[1:])
    launch(SERVICES[1:])


def stage(built):
    if not built:
        print("Building local artifacts only. Run the verification suite separately.", flush=True)
        subprocess.run(["./mvnw", "-DskipTests", "package"], cwd=BASE.parent / "backend", check=True)
        for args in (["install", "--frozen-lockfile"], ["run", "build:demo"]):
            subprocess.run(["bun", *args], cwd=BASE.parent / "frontend", check=True)
    build.stage()
    build.bundle()
    HOST.mkdir(parents=True, exist_ok=True, mode=0o700)
    with tempfile.TemporaryDirectory(dir=HOST) as tmp:
        new = unpack(BASE / "bundles/agent-trust-demo.tar.gz", Path(tmp), build.HOST_FILES)
        migrations(new)
        down()
        for name in CONTROL | SCRIPTS:
            shutil.copyfile(build.HOST_FILES / name, HOST / name)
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
