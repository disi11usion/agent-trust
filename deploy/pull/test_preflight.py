"""Validate the automatic upgrade gates without inspecting a real deployment."""
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import update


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

    def probe(self, count=14, healthy=True, mib=32):
        ids = [str(i) for i in range(count)]
        statuses = ["healthy"] * (count - 1) + ["healthy" if healthy else "unhealthy"]
        with patch("subprocess.check_output", side_effect=[
                "\n".join(ids), "\n".join(statuses), *[str(mib*1024**2)] * count]) as execute:
            update.preflight()
            self.assertEqual(execute.call_count, count + 2)

    def test_preflight_reads_every_service(self):
        self.probe()

    def test_incomplete_unhealthy_or_over_budget_stack(self):
        for args in (dict(count=13), dict(healthy=False), dict(mib=220)):
            with self.subTest(**args), self.assertRaises(RuntimeError):
                self.probe(**args)
