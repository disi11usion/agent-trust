"""Check the protected parent and the two host Caddy socket directories."""
import grp
import os
from pathlib import Path
import stat

ROOT = Path("/srv/agent-trust")


def check_layout():
    # The parent grants traversal to caddy, not to other local accounts.
    if ROOT.lstat().st_gid != grp.getgrnam("caddy").gr_gid:
        raise RuntimeError("Gateway group must be caddy")
    for path, mode in [(ROOT, 0o710), (ROOT / "run", 0o755), (ROOT / "run-trace", 0o755)]:
        info = path.lstat()
        if (not stat.S_ISDIR(info.st_mode) or info.st_uid != os.getuid()
                or stat.S_IMODE(info.st_mode) != mode):
            raise RuntimeError("Unexpected host Caddy directory: " + str(path))
