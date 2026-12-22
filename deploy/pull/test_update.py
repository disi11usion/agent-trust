"""Exercise activation and recovery using a disposable fake host."""
import io
import os
from pathlib import Path
import tarfile
import tempfile
import unittest
from unittest.mock import Mock, patch
from zipfile import ZipFile

import update
from update import health, restart
from payload import CONTROL, REQUIRED, unpack

SHA = "a" * 40


def jar(version, append=False, changed=False):
    output = io.BytesIO()
    with ZipFile(output, "w") as archive:
        archive.writestr("version", version)
        archive.writestr("BOOT-INF/classes/db/migration/V1.sql", b"x" if changed else b"original")
        if append:
            archive.writestr("BOOT-INF/classes/db/migration/V2.sql", b"new")
    return output.getvalue()


def bundle(extra=None, **options):
    path = Path("release.tar.gz")
    with tarfile.open(path, "w:gz") as archive:
        for name in sorted(REQUIRED | {"release/workbench/assets/app.js"}):
            content = jar("new", **options) if name == "release/app.jar" else b"static"
            entry = tarfile.TarInfo(name)
            entry.size = len(content)
            archive.addfile(entry, io.BytesIO(content))
        if extra:
            archive.addfile(extra)
    return path


class UpdateTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.addCleanup(os.chdir, os.getcwd())
        os.chdir(tmp.name)
        update.STATE.mkdir(parents=True)
        update.ACTIVE.mkdir()
        self.active = update.ACTIVE / "app.jar"
        self.active.write_bytes(jar("old"))
        for name in CONTROL:
            Path(name).write_bytes(b"static")
        self.api = Mock()
        self.api.head.return_value = SHA
        self.api.candidate.return_value = {"id": 9}
        self.api.download.return_value = bundle()
        for name in ("health", "restart", "backup"):
            swap = patch.object(update, name)
            swap.start()
            self.addCleanup(swap.stop)

    def test_restart_only_application_containers(self):
        with patch("subprocess.run") as run:
            restart()
        command = run.call_args.args[0]
        self.assertEqual(command[-2:], ["api", "edge"])
        self.assertIn("--no-deps", command)
        self.assertIn("--wait", command)
        self.assertNotIn("postgres", command)
        update.health.assert_called_once()

    def test_local_https_requires_domain_and_empty_session(self):
        with patch("subprocess.check_output", side_effect=[b"AgentTrust", b"[{}]"]) as get:
            with self.assertRaisesRegex(RuntimeError, "HTTPS"):
                health()
        command = get.call_args.args[0]
        self.assertIn(update.HOST + ":443:127.0.0.1", command)
        self.assertEqual(command[-1], "https://" + update.HOST + "/api/tasks")

    def test_rejected_replacement_artifact(self):
        self.api.candidate.side_effect = [{"id": 9}, {"id": 10}]
        update.poll(self.api)
        update.restart.assert_not_called()
        self.assertFalse(update.PENDING.exists())

    def test_failed_rollback_leaves_interlock(self):
        update.restart.side_effect = RuntimeError("unhealthy")
        with self.assertRaises(RuntimeError):
            update.poll(self.api)
        self.assertTrue(update.PENDING.exists())
        self.assertFalse(update.CURRENT.exists())
        self.assertEqual(update.restart.call_count, 2)

    def test_success_then_idempotent(self):
        before = self.active.read_bytes()
        update.poll(self.api)
        self.assertEqual((update.PREVIOUS / "app.jar").read_bytes(), before)
        self.assertNotEqual(self.active.read_bytes(), before)
        self.assertEqual(update.CURRENT.read_text().strip(), SHA)
        self.assertFalse(Path("backup.sh").exists())
        update.poll(self.api)
        self.api.download.assert_called_once()
        update.backup.assert_called_once()
        update.restart.assert_called_once()

    def test_no_activation_when_superseded(self):
        self.api.head.side_effect = [SHA, "b" * 40]
        update.poll(self.api)
        update.restart.assert_not_called()
        self.assertFalse(update.CURRENT.exists())

    def test_no_release_or_check_only(self):
        self.api.candidate.side_effect = [None, {"id": 9}]
        update.poll(self.api)
        self.api.download.assert_not_called()
        update.poll(self.api, check=True)
        update.backup.assert_not_called()
        update.restart.assert_not_called()

    def test_backup_failure_blocks_activation(self):
        update.backup.side_effect = RuntimeError("backup failed")
        with self.assertRaisesRegex(RuntimeError, "backup failed"):
            update.poll(self.api)
        update.restart.assert_not_called()
        self.assertFalse(update.PENDING.exists())

    def test_rollback_and_quarantine(self):
        before = self.active.read_bytes()
        update.restart.side_effect = [RuntimeError("unhealthy"), None]
        with self.assertRaisesRegex(RuntimeError, "Restored"):
            update.poll(self.api)
        self.assertEqual(self.active.read_bytes(), before)
        self.assertEqual(update.restart.call_count, 2)
        self.assertFalse(update.CURRENT.exists())
        with self.assertRaisesRegex(RuntimeError, "rolled back"):
            update.poll(self.api)
        self.api.download.assert_called_once()

    def test_migration_failure_interlocks(self):
        bundle(append=True)
        update.restart.side_effect = RuntimeError("unhealthy")
        with self.assertRaisesRegex(RuntimeError, "Migration"):
            update.poll(self.api)
        self.assertTrue((update.PREVIOUS / "app.jar").is_file())
        with self.assertRaisesRegex(RuntimeError, "Interrupted"):
            update.poll(self.api)
        update.restart.assert_called_once()

    def test_refuse_rewritten_history_and_infrastructure(self):
        bundle(changed=True)
        with self.assertRaisesRegex(ValueError, "Flyway"):
            update.poll(self.api)
        Path("compose.yaml").write_text("different")
        with self.assertRaisesRegex(ValueError, "infrastructure"):
            update.poll(self.api)
        update.backup.assert_not_called()

    def test_refuse_archive_traversal_symlinks_and_duplicates(self):
        link = tarfile.TarInfo("release/workbench/assets/link.js")
        link.type = tarfile.SYMTYPE
        link.linkname = "/etc/passwd"
        for extra in [link, tarfile.TarInfo("../outside"), tarfile.TarInfo("release/app.jar")]:
            with tempfile.TemporaryDirectory() as tmp, self.assertRaises(ValueError):
                unpack(bundle(extra), Path(tmp), Path.cwd())
        self.assertFalse(Path("outside").exists())
