"""Validate the bundle without installing scripts or replacing host-managed files."""
import hashlib
import json
import re
import platform
import shutil
import sys
import tarfile
import tempfile
from pathlib import Path
from zipfile import ZipFile

CONTROL = {"manifest.json"}
BINARIES = {"release/bin/agent", "release/bin/merchant", "release/bin/orchestrator"}


def manifest(base):
    # The artifact can request a manual control upgrade, never install one.
    paths = [base / name for name in ("stack.py", "snapshot.py", "manage.py", "rehearsal/runtime.py")]
    patterns = [("host", "Caddyfile*"), ("host", "*.sh"), ("podman", "*.yaml"),
                ("pull", "*.py"), ("pull", "*.service"), ("pull", "*.timer")]
    for folder, pattern in patterns:
        paths.extend(p for p in (base / folder).glob(pattern) if p.is_file())
    files = {str(p.relative_to(base)): hashlib.sha256(p.read_bytes()).hexdigest() for p in paths}
    return json.dumps({"podman": "6.2.1", "controls": files}, sort_keys=True).encode()


STATIC = {"index.html", "theme.js", "mark.svg", "fonts/figtree/latin.woff2", "fonts/figtree/OFL.txt"}
APPS = ("business", "trace")
REQUIRED = CONTROL | BINARIES | {"release/app.jar"} | {
    f"release/{app}/{file}" for app in APPS for file in {"server.js", *("dist/"+p for p in STATIC)}
}
ASSET = re.compile(r"release/(business|trace)/dist/assets/[a-zA-Z0-9_.-]+\.(js|css|woff2)")


def verify_elf(path):
    machine = {"x86_64": 62, "amd64": 62, "arm64": 183, "aarch64": 183}.get(platform.machine().lower())
    with path.open("rb") as binary:
        header = binary.read(64)
    if (len(header) != 64 or header[:7] != b"\x7fELF\x02\x01\x01"
            or int.from_bytes(header[16:18], "little") not in (2, 3)
            or int.from_bytes(header[18:20], "little") != machine):
        raise ValueError("Expected a native Linux executable for this host")


def unpack(bundle, stage, host):
    seen = set()
    total = 0
    with tarfile.open(bundle, "r:gz") as archive:
        for entry in archive:
            path = entry.name
            total += entry.size
            if (not entry.isfile() or path in seen or not 0 < entry.size
                    or total > 256 * 1024 * 1024 or len(seen) >= 4096
                    or (path not in REQUIRED and not ASSET.fullmatch(path))):
                raise ValueError("Invalid runtime bundle member")
            seen.add(path)
            with archive.extractfile(entry) as source:
                if path in CONTROL:
                    if entry.size > 1024 * 1024 or source.read() != manifest(host):
                        raise ValueError(f"Manual infrastructure update required for {path}")
                    continue
                target = stage / path
                target.parent.mkdir(parents=True, exist_ok=True)
                with target.open("xb") as out:
                    shutil.copyfileobj(source, out)
                if path in BINARIES:
                    verify_elf(target)
                    target.chmod(0o755)
                else:
                    target.chmod(0o644)
    if not REQUIRED <= seen or not all(any(p.startswith("release/"+app+"/") and p.endswith(".js") and ASSET.fullmatch(p) for p in seen) for app in APPS):
        raise ValueError("Incomplete deployment bundle")
    release = stage / "release"
    # Container users must be able to traverse the bind mounts even with UMask=0077.
    for directory in [release, *release.rglob("*")]:
        if directory.is_dir():
            directory.chmod(0o755)
    return release


def migrations(release):
    prefix = "BOOT-INF/classes/db/migration/"
    with ZipFile(release / "app.jar") as jar:
        files = [p for p in jar.namelist() if p.startswith(prefix) and not p.endswith("/")]
        if not files or len(files) != len(set(files)):
            raise ValueError("Missing or duplicate migration resources")
        return {p: hashlib.sha256(jar.read(p)).digest() for p in files}


def same_schema(current, candidate):
    previous, new = migrations(current), migrations(candidate)
    if not previous.items() <= new.items():
        raise ValueError("Existing Flyway migrations may not be replaced or removed")
    return previous == new


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as tmp:
        migrations(unpack(Path(sys.argv[1]), Path(tmp), Path(__file__).resolve().parents[1]))
    print("Runtime bundle verified")
