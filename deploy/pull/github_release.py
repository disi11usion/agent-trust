"""Read one verified push from the deployment branch. No write credentials required."""
import hashlib
import json
import re
import shutil
import urllib.request
from urllib.parse import urlsplit
from zipfile import ZipFile

REPO = "disi11usion/agent-trust"
API = f"https://api.github.com/repos/{REPO}"
BUNDLE = "agent-trust-demo.tar.gz"
MAX_SIZE = 128 * 1024 * 1024


class SecureRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if urlsplit(newurl).scheme != "https":
            raise ValueError("Insecure artifact redirect")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


class GitHub:
    def __init__(self, token_file):
        if token_file.stat().st_mode & 0o077:
            raise PermissionError("Restrict the GitHub token file to its owner")
        self.token = token_file.read_text().strip()
        if not self.token:
            raise ValueError("Missing GitHub token")
        self.opener = urllib.request.build_opener(SecureRedirect())

    def request(self, path):
        req = urllib.request.Request(API + path, headers={"Accept": "application/vnd.github+json"})
        # GitHub redirects downloads to a signed URL. Never forward the API token.
        req.add_unredirected_header("Authorization", "Bearer " + self.token)
        return self.opener.open(req, timeout=30)

    def get(self, path):
        with self.request(path) as response:
            return json.load(response)

    def head(self):
        sha = self.get("/git/ref/heads/deployment")["object"]["sha"]
        if not re.fullmatch("[a-f0-9]{40}", sha):
            raise ValueError("Unexpected commit ID")
        return sha

    def candidate(self, sha):
        runs = self.get("/actions/workflows/ci.yml/runs?branch=deployment&event=push"
                        f"&head_sha={sha}&per_page=10")["workflow_runs"]
        if not runs:
            return None
        run = max(runs, key=lambda item: item["run_number"])
        if (run["head_sha"] != sha or run["head_branch"] != "deployment"
                or run["head_repository"]["full_name"] != REPO or run["event"] != "push"
                or run["path"] != ".github/workflows/ci.yml"
                or run["status"] != "completed" or run["conclusion"] != "success"):
            return None
        name = f"agent-trust-demo-{sha}-{int(run['run_attempt'])}"
        items = self.get(f"/actions/runs/{int(run['id'])}/artifacts?name={name}")["artifacts"]
        matches = [a for a in items if a["name"] == name and not a["expired"]]
        if len(matches) != 1:
            raise ValueError("Missing, expired or ambiguous deployment artifact")
        return matches[0]

    def download(self, item, stage):
        path = stage / "artifact.zip"
        with self.request(f"/actions/artifacts/{int(item['id'])}/zip") as stream, path.open("xb") as out:
            digest = hashlib.sha256()
            while chunk := stream.read(1024 * 1024):
                if out.tell() + len(chunk) > MAX_SIZE:
                    raise ValueError("Artifact too large")
                digest.update(chunk)
                out.write(chunk)
        if item["digest"] != "sha256:" + digest.hexdigest():
            raise ValueError("GitHub artifact digest mismatch")
        with ZipFile(path) as archive:
            if archive.namelist() != [BUNDLE] or archive.getinfo(BUNDLE).file_size > MAX_SIZE:
                raise ValueError("Unexpected artifact contents")
            with archive.open(BUNDLE) as source, (stage / BUNDLE).open("xb") as output:
                shutil.copyfileobj(source, output)
        return stage / BUNDLE
