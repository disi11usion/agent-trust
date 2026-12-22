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
