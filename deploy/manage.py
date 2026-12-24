"""Installed Linux user entry point. Never run an unverified artifact as host code."""
import argparse
import fcntl
import os
from pathlib import Path
import sys
import tempfile

from rehearsal import runtime as engine


def provision(update, github):
    if update.ACTIVE.exists() or update.CURRENT.exists() or update.PENDING.exists():
        raise RuntimeError("Refusing to replace an existing release")
    sha = github.head()
    item = github.candidate(sha)
    if not item:
        raise RuntimeError("No successful release for the deployment head")
    with tempfile.TemporaryDirectory(dir=update.STATE) as tmp:
        stage = Path(tmp)
        candidate = update.unpack(github.download(item, stage), stage, engine.BASE)
        update.migrations(candidate)
        if github.head() != sha or (github.candidate(sha) or {}).get("id") != item["id"]:
            raise RuntimeError("Superseded bootstrap")
        candidate.rename(update.ACTIVE)
        (update.STATE / "initial").write_text(sha + "\n")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("action", choices=["bootstrap", "start", "stop", "check", "pull", "backup", "status"])
    action = parser.parse_args().action
    engine.select_demo()
    if Path.cwd() != engine.HOST or engine.HOST.is_symlink():
        raise RuntimeError("Unexpected installation path")
    sys.path.insert(0, str(engine.BASE / "pull"))
    import update
    from gateway import check_layout
    import stack

    os.umask(0o077)
    with (update.STATE / "lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | (0 if action == "stop" else fcntl.LOCK_NB))
        engine.guard()
        if action == "stop":
            stack.down()
            return
        engine.settings()
        check_layout()
        for name in ("business.pk8", "query/business", "query/trace"):
            path = engine.ENV.parent / name
            if not path.is_file() or path.is_symlink() or not path.stat().st_size:
                raise RuntimeError("Missing application credentials: " + name)
        if update.PENDING.exists():
            raise RuntimeError("Interrupted switch. Inspect release and database before recovery.")
        if action == "bootstrap":
            provision(update, update.GitHub(update.STATE / "token"))
        elif action == "start":
            if not update.ACTIVE.is_dir():
                raise RuntimeError("Provision release first")
            stack.down()
            stack.up()
            update.publish_site(update.ACTIVE)
            update.health()
            initial = update.STATE / "initial"
            if initial.exists():
                initial.replace(update.CURRENT)
        else:
            update.preflight()
            if action == "backup":
                try:
                    update.backup()
                finally:
                    update.resume()
                update.health()
            elif action == "status":
                update.health()
            else:
                update.poll(update.GitHub(update.STATE / "token"), action == "check")


if __name__ == "__main__":
    main()
