"""Host Caddy needs only the two protected socket directories."""
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch

import gateway


class GatewayTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name) / "host"
        self.root.mkdir()
        self.root.chmod(0o710)
        for directory in ("run", "run-trace"):
            (self.root / directory).mkdir()
            (self.root / directory).chmod(0o755)
        group = patch("gateway.grp.getgrnam", return_value=Mock(gr_gid=self.root.stat().st_gid))
        group.start()
        self.addCleanup(group.stop)
        mock = patch.object(gateway, "ROOT", self.root)
        mock.start()
        self.addCleanup(mock.stop)

    def test_only_the_socket_layout_is_required(self):
        gateway.check_layout()
        with patch("gateway.grp.getgrnam", return_value=Mock(gr_gid=-1)), self.assertRaises(RuntimeError):
            gateway.check_layout()

    def test_parent_and_socket_permissions_are_enforced(self):
        for name, mode in ((".", 0o755), ("run", 0o777), ("run-trace", 0o777)):
            path = self.root / name
            original = path.stat().st_mode
            with self.subTest(directory=name):
                path.chmod(mode)
                with self.assertRaises(RuntimeError):
                    gateway.check_layout()
                path.chmod(original)

    def test_socket_directories_must_not_be_symlinks(self):
        for name in ("run", "run-trace"):
            path = self.root / name
            target = path.rename(self.root / (name + "-original"))
            path.symlink_to(target, target_is_directory=True)
            with self.assertRaises(RuntimeError):
                gateway.check_layout()
            path.unlink()
            target.rename(path)
