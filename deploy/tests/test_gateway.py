"""Host publication and production-only topology regression tests."""
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch

import gateway
from rehearsal.runtime import BASE


class GatewayTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.release = Path(tmp.name) / "release"
        self.page = self.release / "workbench/index.html"
        self.page.parent.mkdir(parents=True)
        self.page.write_text("old")
        self.root = Path(tmp.name) / "host"
        self.root.mkdir()
        self.root.chmod(0o710)
        for directory in ("sites", "run", "run-orchestrator"):
            (self.root / directory).mkdir()
            (self.root / directory).chmod(0o755)
        self.link = self.root / "sites/current"
        group = patch("gateway.grp.getgrnam", return_value=Mock(gr_gid=self.root.stat().st_gid))
        group.start()
        self.addCleanup(group.stop)
        mock = patch.object(gateway, "ROOT", self.root)
        mock.start()
        self.addCleanup(mock.stop)

    def test_switch_and_restore_site_without_exposing_jar(self):
        (self.release / "app.jar").write_text("internal")
        for content in ["old", "new", "old"]:
            self.page.write_text(content)
            gateway.publish_site(self.release)
            self.assertEqual((self.link / "index.html").read_text(), content)
            self.assertFalse((self.link / "app.jar").exists())
            self.assertEqual(len(list(self.link.parent.glob("web-*"))), 1)

    def test_untrusted_paths_do_not_replace_active_site(self):
        gateway.publish_site(self.release)
        self.root.chmod(0o755)
        with self.assertRaises(RuntimeError):
            gateway.publish_site(self.release)
        self.root.chmod(0o710)
        self.page.unlink()
        self.page.symlink_to("../app.jar")
        with self.assertRaises(RuntimeError):
            gateway.publish_site(self.release)
        self.assertEqual((self.link / "index.html").read_text(), "old")

    def test_installed_topology(self):
        # Import once in a fresh interpreter so rehearsal module constants stay isolated.
        code = """
import sys
from pathlib import Path
from rehearsal import runtime as engine
engine.BASE = Path.home() / "agent-trust/control"
sys.platform = "linux"
engine.select_demo()
import stack
assert len(engine.SERVICES) == 15 and "edge" not in engine.SERVICES
assert set(stack.NETWORKS) == set(engine.SERVICES)
assert len(stack.LINKS) == 29 and "api" not in stack.LINKS and "edge" not in stack.LINKS
"""
        subprocess.run([sys.executable, "-B", "-c", code], cwd=BASE, check=True)
