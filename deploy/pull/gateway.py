"""Publish only the verified workbench; Caddy has no access to the release or credential tree."""
import grp
import os
from pathlib import Path
import shutil
import stat
import tempfile

ROOT = Path("/srv/agent-trust")


def check_layout():
    # The parent grants traversal to caddy, not to other local accounts.
    if ROOT.lstat().st_gid != grp.getgrnam("caddy").gr_gid:
        raise RuntimeError("Gateway group must be caddy")
    for path, mode in [(ROOT, 0o710), (ROOT / "run", 0o755), (ROOT / "run-orchestrator", 0o755), (ROOT / "sites", 0o755)]:
        info = path.lstat()
        if (not stat.S_ISDIR(info.st_mode) or info.st_uid != os.getuid()
                or stat.S_IMODE(info.st_mode) != mode):
            raise RuntimeError("Unexpected host Caddy directory: " + str(path))


def publish_site(release):
    check_layout()
    root = ROOT / "sites"
    source = release / "workbench"
    if (not (source / "index.html").is_file() or source.is_symlink()
            or any(p.is_symlink() for p in source.rglob("*"))):
        raise RuntimeError("Invalid workbench")
    link = root / "current"
    previous = link.readlink() if link.is_symlink() else None
    if previous and (len(previous.parts) != 1 or not previous.name.startswith("web-")):
        raise RuntimeError("Unexpected site pointer")
    target = Path(tempfile.mkdtemp(prefix="web-", dir=root))
    try:
        shutil.copytree(source, target, dirs_exist_ok=True)
        # Rename a complete site pointer on one filesystem, including on rollback.
        with tempfile.TemporaryDirectory(dir=root) as tmp:
            pending = Path(tmp) / "current"
            pending.symlink_to(target.name)
            pending.replace(link)
    except Exception:
        shutil.rmtree(target)
        raise
    if previous:
        shutil.rmtree(root / previous)
