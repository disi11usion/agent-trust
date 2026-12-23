"""Validate the release layout and automatic upgrade gates without a real deployment."""
import os
from pathlib import Path
import tarfile
import tempfile
import zipfile
import unittest
from unittest.mock import patch

import build
import update
from pull.payload import CONTROL, REQUIRED, manifest


class PackagingTest(unittest.TestCase):
    def test_host_files_stay_flat_and_private_data_stays_out(self):
        self.assertIn("release/bin/orchestrator", REQUIRED)
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            for name in REQUIRED | {"release/workbench/assets/app.js", "private/reader", "release/private.key"}:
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
                    self.assertCountEqual(runtime.getnames(), REQUIRED | {"release/workbench/assets/app.js"})
                    for name in CONTROL:
                        self.assertEqual(runtime.extractfile(name).read(), manifest(build.HOST_FILES.parent))
                with zipfile.ZipFile(build.BUNDLES / "agent-trust-site.zip") as static:
                    self.assertNotIn("private.key", static.namelist())
                    self.assertIn("index.html", static.namelist())

    def test_reject_unsupported_target_before_running_rustup(self):
        with patch("subprocess.check_output") as command, self.assertRaises(ValueError):
            build.linux("unknown")
        command.assert_not_called()


class PreflightTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.addCleanup(os.chdir, os.getcwd())
        os.chdir(tmp.name)
        Path("release").mkdir()
        for name in ("verify_elf", "subprocess.run"):
            mock = patch("update." + name)
            mock.start()
            self.addCleanup(mock.stop)

    def probe(self, count=15, healthy=True, mib=32, names=None):
        import json
        from unittest.mock import Mock
        engine = update.engine
        services = engine.BUSINESS
        pods = [engine.pod(s) if s in services else s for s in (names or services)][:count]
        def output(*args):
            if args[0] == "stats":
                return "\n".join(json.dumps(dict(ContainerID=s, MemUsage=1024)) for s in services)
            return str(mib * 1024**2)
        with patch.multiple(engine, DEMO=True, SERVICES=services, settings=Mock(), owned=lambda kind: pods if kind == "pod" else [engine.PROJECT + "_" + n for n in update.stack.LINKS],
                            output=output, container=str, infra=str,
                            wait=Mock(side_effect=None if healthy else RuntimeError("unhealthy"))):
            update.preflight()
            engine.wait.assert_called_once_with(*services)

    def test_preflight_reads_every_service(self):
        self.assertEqual(set(update.WORKERS), {"merchant", "calendar", "orchestrator", *update.engine.WORKERS})
        self.probe()
        self.assertCountEqual([call.args[0].name for call in update.verify_elf.call_args_list],
                              ["agent", "merchant", "orchestrator"])

    def test_duplicate_or_unknown_service_cannot_replace_a_required_role(self):
        for replacement in ("merchant", "unrelated"):
            services = [*update.WORKERS, "postgres", replacement]
            with self.subTest(replacement=replacement), self.assertRaisesRegex(RuntimeError, "Unexpected service"):
                self.probe(names=services)

    def test_incomplete_unhealthy_or_over_budget_stack(self):
        for args in (dict(count=14), dict(healthy=False), dict(mib=205)):
            with self.subTest(**args), self.assertRaises(RuntimeError):
                self.probe(**args)
