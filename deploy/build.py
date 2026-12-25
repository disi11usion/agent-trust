"""Build Linux binaries and package the workbench and static site without publishing."""
import argparse
import hashlib
import io
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import zipfile

from pull.payload import BINARIES, manifest

BASE = Path(__file__).resolve().parent
HOST_FILES = BASE / "host"
RELEASE = BASE / "release"
BUNDLES = BASE / "bundles"
APPS = BASE.parent / "apps"


def linux(arch):
    cpu = {"arm64": "aarch64", "aarch64": "aarch64", "amd64": "x86_64", "x86_64": "x86_64"}.get(arch)
    if not cpu:
        raise ValueError("Expected arm64 or amd64")
    target = cpu + "-unknown-linux-musl"
    workspace = BASE.parent / "mock-agents"
    installed = subprocess.check_output(["rustup", "target", "list", "--installed"], cwd=workspace, text=True)
    if target not in installed.splitlines():
        subprocess.run(["rustup", "target", "add", target], cwd=workspace, stdout=sys.stderr, check=True)
    key = "CARGO_TARGET_" + target.upper().replace("-", "_") + "_LINKER"
    subprocess.run(["cargo", "build", "--locked", "--release", "--workspace", "--target", target],
                   cwd=workspace, env={**os.environ, key: "rust-lld"}, stdout=sys.stderr, check=True)
    return target


def stage():
    jars = list((BASE.parent / "backend/target").glob("agent-trust-*.jar"))
    sites = [APPS / name / "dist" for name in ("business","trace")]
    if len(jars) != 1 or not jars[0].stat().st_size or not all((site / "index.html").is_file() for site in sites):
        raise ValueError("Build the backend and workbench first")
    origin = os.getenv("WORKBENCH_URL") or "https://localhost:8443"
    if not re.fullmatch(r"https://[a-z0-9.-]+(:[0-9]+)?", origin):
        raise ValueError("Invalid workbench origin")
    target = linux(os.getenv("DIST_ARCH") or platform.machine())
    binaries = BASE.parent / "mock-agents/target" / target / "release"
    private = BASE / "private"
    private.mkdir(exist_ok=True, mode=0o700)
    with tempfile.TemporaryDirectory(dir=private) as tmp:
        new = Path(tmp) / "release"
        (new / "bin").mkdir(parents=True)
        for path in BINARIES:
            dest = Path(tmp) / path
            shutil.copyfile(binaries / dest.name, dest)
            dest.chmod(0o755)
        shutil.copy(jars[0], new / "app.jar")
        for source in sites:
            target = new / source.parent.name
            shutil.copytree(source, target / "dist", symlinks=True)
            subprocess.run(["bun", "build", "server.ts", "--target=bun", "--outfile", target / "server.js"],
                           cwd=source.parent, check=True)

        site = new / "site"
        site.mkdir()
        for path in (APPS / "shared" / "src/tokens.css", APPS / "shared" / "public/mark.svg",
                     BASE / "site/style.css", BASE / "site/_headers"):
            shutil.copy(path, site)
        shutil.copytree(APPS / "shared" / "public/fonts", site / "fonts", symlinks=True)
        html = (BASE / "site/index.html").read_text()
        (site / "index.html").write_text(html.replace("__WORKBENCH__", origin))
        previous = private / ("previous-" + Path(tmp).name)
        if RELEASE.exists():
            RELEASE.rename(previous)
        try:
            new.rename(RELEASE)
        except OSError:
            if previous.exists():
                previous.rename(RELEASE)
            raise
    print("Packaged deploy/release")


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


def bundle():
    BUNDLES.mkdir(exist_ok=True)
    runtime = BUNDLES / "agent-trust-demo.tar.gz"
    static = BUNDLES / "agent-trust-site.zip"
    with tarfile.open(runtime, "w:gz") as archive:
        data = manifest(HOST_FILES.parent)
        header = tarfile.TarInfo("manifest.json")
        header.size = len(data)
        archive.addfile(header, io.BytesIO(data))
        for name in sorted(BINARIES | {"release/app.jar"}):
            archive.add(verified(BASE / name), arcname=name, recursive=False)
        for role in ("business", "trace"):
            app = RELEASE / role
            for item in [verified(app / "server.js"), *web_files(app / "dist")]:
                archive.add(item, arcname=item.relative_to(BASE), recursive=False)
    with zipfile.ZipFile(static, "w", zipfile.ZIP_DEFLATED) as archive:
        for item in web_files(RELEASE / "site", site=True):
            archive.write(item, item.relative_to(RELEASE / "site"))
    with (BUNDLES / "SHA256SUMS").open("w") as checksums:
        for item in (runtime, static):
            with item.open("rb") as stream:
                print(hashlib.file_digest(stream, "sha256").hexdigest(), " " + item.name, file=checksums)
            print("Packaged", item.name, item.stat().st_size, "bytes")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--linux", metavar="ARCH", help="Cross-build only (amd64 or arm64)")
    mode.add_argument("--stage-only", action="store_true", help="Prepare deploy/release without archives")
    mode.add_argument("--bundle-only", action="store_true", help="Archive an existing deploy/release")
    args = parser.parse_args()
    if args.linux:
        print(linux(args.linux))
        return
    if not args.bundle_only:
        stage()
    if not args.stage_only:
        bundle()


if __name__ == "__main__":
    main()
