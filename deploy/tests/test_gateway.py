"""Protect the published site from private files and untrusted paths."""
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch

import gateway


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

    def test_untrusted_paths_do_not_replace_active_site(self):
        (self.release / "app.jar").write_text("internal")
        gateway.publish_site(self.release)
        self.assertFalse((self.link / "app.jar").exists())
        self.root.chmod(0o755)
        with self.assertRaises(RuntimeError):
            gateway.publish_site(self.release)
        self.root.chmod(0o710)
        self.page.unlink()
        self.page.symlink_to("../app.jar")
        with self.assertRaises(RuntimeError):
            gateway.publish_site(self.release)
        self.assertEqual((self.link / "index.html").read_text(), "old")
