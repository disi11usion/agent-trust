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
from pull.payload import CONTROL, REQUIRED, SCRIPTS


class PackagingTest(unittest.TestCase):
    def test_host_files_stay_flat_and_private_data_stays_out(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            for name in REQUIRED | {"release/workbench/assets/app.js", "private/reader", "release/private.key"}:
                if name in CONTROL | SCRIPTS:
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
                    for name in CONTROL | SCRIPTS:
                        self.assertEqual(runtime.extractfile(name).read(), (build.HOST_FILES / name).read_bytes())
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
        demo = Path("private/demo")
        demo.mkdir(parents=True)
        (demo / "runtime.env").write_text(
            f"DEMO_HOST={update.HOST}\nDEMO_PRIVATE=./private/demo\nDEMO_ORIGIN=https://{update.HOST}\n"
            "DEMO_DATABASE=agent_trust_demo\nDEMO_CADDYFILE=private/demo/Caddyfile.domain\n")
        (demo / "Caddyfile.domain").touch()
        Path("release").mkdir()
        for name in ("verify_elf", "subprocess.run"):
            mock = patch("update." + name)
            mock.start()
            self.addCleanup(mock.stop)

    def probe(self, count=14, healthy=True, mib=32, names=None):
        ids = [str(i) for i in range(count)]
        statuses = ["healthy"] * (count - 1) + ["healthy" if healthy else "unhealthy"]
        services = names or [*update.WORKERS, "postgres", "api", "edge"]

        def output(command, **kwargs):
            if "ps" in command:
                return "\n".join(ids)
            if "inspect" in command:
                self.assertIn("com.docker.compose.service", command[command.index("-f") + 1])
                return "\n".join(f"{name} {state}" for name, state in zip(services, statuses))
            return str(mib * 1024**2)

        with patch("subprocess.check_output", side_effect=output) as execute:
            update.preflight()
            self.assertEqual(execute.call_count, count + 2)

    def test_preflight_reads_every_service(self):
        self.probe()

    def test_duplicate_or_unknown_service_cannot_replace_a_required_role(self):
        for replacement in ("merchant", "unrelated"):
            services = [*update.WORKERS, "postgres", "api", replacement]
            with self.subTest(replacement=replacement), self.assertRaisesRegex(RuntimeError, "Unexpected service"):
                self.probe(names=services)

    def test_incomplete_unhealthy_or_over_budget_stack(self):
        for args in (dict(count=13), dict(healthy=False), dict(mib=220)):
            with self.subTest(**args), self.assertRaises(RuntimeError):
                self.probe(**args)
