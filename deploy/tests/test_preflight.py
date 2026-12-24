"""Validate the release layout without a real deployment."""
from pathlib import Path
import tarfile
import tempfile
import zipfile
import unittest
from unittest.mock import patch

import build
from pull.payload import CONTROL, REQUIRED, manifest


class PackagingTest(unittest.TestCase):
    def test_host_files_stay_flat_and_private_data_stays_out(self):
        self.assertIn("release/bin/orchestrator", REQUIRED)
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            for name in REQUIRED | {"release/business/dist/assets/app.js","release/trace/dist/assets/app.js", "private/reader", "release/private.key"}:
                if name in CONTROL:
                    continue
                path = root / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(b"sample")
            site = root / "release/site"
            for name in ("index.html", "mark.svg", "fonts/figtree/latin.woff2", "fonts/figtree/OFL.txt",
                         "style.css", "tokens.css", "_headers", "private.key"):
                (site / name).parent.mkdir(parents=True, exist_ok=True)
                (site / name).write_bytes(b"sample")
            with patch.multiple(build, BASE=root, RELEASE=root / "release", BUNDLES=root / "bundles"):
                build.bundle()
                with tarfile.open(build.BUNDLES / "agent-trust-demo.tar.gz") as runtime:
                    self.assertCountEqual(runtime.getnames(), REQUIRED | {"release/business/dist/assets/app.js","release/trace/dist/assets/app.js"})
                    for name in CONTROL:
                        self.assertEqual(runtime.extractfile(name).read(), manifest(build.HOST_FILES.parent))
                with zipfile.ZipFile(build.BUNDLES / "agent-trust-site.zip") as static:
                    self.assertNotIn("private.key", static.namelist())
                    self.assertIn("index.html", static.namelist())
