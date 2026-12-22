"""Split the static preview from the private runtime. No publishing or credential handling."""
import hashlib
from pathlib import Path
import tarfile
import zipfile

base = Path(__file__).resolve().parent
release = base / "release"
out = base / "bundles"
out.mkdir(exist_ok=True)


def verified(path):
    if not path.is_file() or path.is_symlink() or path.resolve() != path:
        raise ValueError(f"Expected a regular release file: {path}")
    return path


def web_files(root, site=False):
    files = ["index.html", "mark.svg", "fonts/figtree/latin.woff2", "fonts/figtree/OFL.txt"]
    if site:
        files.extend(["style.css", "tokens.css", "_headers"])
    else:
        files.append("theme.js")
        assets = sorted(p for p in (root / "assets").iterdir() if p.suffix in (".js", ".css", ".woff2"))
        if not assets:
            raise ValueError("Missing workbench assets")
        files.extend(p.relative_to(root).as_posix() for p in assets)
    return [verified(root / file) for file in files]


runtime = out / "agent-trust-demo.tar.gz"
static = out / "agent-trust-site.zip"
files = [verified(base / file) for file in (
    "compose.yaml", "Caddyfile", "init-db.sh", "prepare.sh", "public-ip.py", "domain.py", "backup.sh", "release/app.jar",
    "release/bin/agent", "release/bin/merchant")]
with tarfile.open(runtime, "w:gz") as archive:
    for item in files + web_files(release / "workbench"):
        archive.add(item, arcname=item.relative_to(base), recursive=False)
with zipfile.ZipFile(static, "w", zipfile.ZIP_DEFLATED) as archive:
    for item in web_files(release / "site", site=True):
        archive.write(item, item.relative_to(release / "site"))

with (out / "SHA256SUMS").open("w") as manifest:
    for item in (runtime, static):
        with item.open("rb") as stream:
            print(hashlib.file_digest(stream, "sha256").hexdigest(), " " + item.name, file=manifest)
        print("Packaged", item.name, item.stat().st_size, "bytes")
