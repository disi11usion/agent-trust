"""Exercise activation and recovery using a disposable fake host."""
import io
import os
import platform
from pathlib import Path
import tarfile
import tempfile
import unittest
from unittest.mock import Mock, call, patch
from zipfile import ZipFile

import manage
import update
from update import backup, resume
from payload import BINARIES, REQUIRED, unpack, manifest

SHA = "a" * 40


def jar(version, append=False, changed=False):
    output = io.BytesIO()
    with ZipFile(output, "w") as archive:
        archive.writestr("version", version)
        archive.writestr("BOOT-INF/classes/db/migration/V1.sql", b"x" if changed else b"original")
        if append:
            archive.writestr("BOOT-INF/classes/db/migration/V2.sql", b"new")
    return output.getvalue()


def elf():
    arch = 183 if platform.machine() in ("arm64", "aarch64") else 62
    return b"\x7fELF\x02\x01\x01" + bytes(9) + b"\x03\x00" + arch.to_bytes(2, "little") + bytes(44)


def bundle(extra=None, missing=None, binary=None, **options):
    path = Path("release.tar.gz")
    with tarfile.open(path, "w:gz") as archive:
        for name in sorted(REQUIRED | {"release/business/dist/assets/app.js","release/trace/dist/assets/app.js"}):
            content = jar("new", **options) if name == "release/app.jar" else b"static"
            if name == "manifest.json":
                content = manifest(Path.cwd())
            if name == missing:
                continue
            if name in BINARIES:
                content = binary or elf()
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
        for name in ("stack.py", "snapshot.py", "manage.py", "rehearsal/runtime.py"):
            Path(name).parent.mkdir(exist_ok=True)
            Path(name).write_bytes(b"static")
        root = patch.object(update.engine, "BASE", Path.cwd())
        root.start()
        self.addCleanup(root.stop)
        self.api = Mock()
        self.api.head.return_value = SHA
        self.api.candidate.return_value = {"id": 9}
        self.api.download.return_value = bundle()
        for name in ("health", "restart", "backup", "resume"):
            swap = patch.object(update, name)
            swap.start()
            self.addCleanup(swap.stop)

    def test_refuse_missing_or_wrong_runtime(self):
        for name in BINARIES:
            with tempfile.TemporaryDirectory() as tmp, self.assertRaises(ValueError):
                unpack(bundle(missing=name), Path(tmp), Path.cwd())
        for blob in (b"Mach-O", elf()[:18] + b"xx" + elf()[20:]):
            with tempfile.TemporaryDirectory() as tmp, self.assertRaises(ValueError):
                unpack(bundle(binary=blob), Path(tmp), Path.cwd())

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
        update.resume.assert_not_called()
        self.assertEqual(Path("snapshot.py").read_bytes(), b"static")
        for name in BINARIES:
            self.assertEqual(Path(name).stat().st_mode & 0o777, 0o755)
        update.poll(self.api)
        self.api.download.assert_called_once()
        update.backup.assert_called_once()
        update.restart.assert_called_once()

    def test_backup_failure_blocks_activation(self):
        trace = Mock()
        trace.output.return_value = "false"
        trace.publish.side_effect = RuntimeError("backup failed")
        update.backup.side_effect = backup
        update.resume.side_effect = resume
        with patch.multiple(update.engine, DEMO=True, stop=trace.stop, start=trace.start, output=trace.output,
                            container=str), patch.object(update, "publish", trace.publish):
            with self.assertRaisesRegex(RuntimeError, "backup failed"):
                update.poll(self.api)
        self.assertEqual([c for c in trace.mock_calls if c[0] != "output"], [
            call.stop("business","trace"), call.stop("orchestrator"), call.stop("merchant", "calendar"), call.stop("api"),
            call.publish(update.engine.ENV.parent, "postgres", update.CERT),
            call.start("api"), call.start("merchant", "calendar"), call.start("orchestrator"),call.start("business","trace")])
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
        update.resume.assert_not_called()
        self.assertTrue((update.PREVIOUS / "app.jar").is_file())
        with self.assertRaisesRegex(RuntimeError, "Interrupted"):
            update.poll(self.api)
        update.restart.assert_called_once()

    def test_refuse_rewritten_history_and_infrastructure(self):
        bundle(changed=True)
        with self.assertRaisesRegex(ValueError, "Flyway"):
            update.poll(self.api)
        Path("stack.py").write_text("different")
        with self.assertRaisesRegex(ValueError, "infrastructure"):
            update.poll(self.api)
        update.backup.assert_not_called()

    def test_refuse_archive_traversal_symlinks_and_duplicates(self):
        link = tarfile.TarInfo("release/business/dist/assets/link.js")
        link.type = tarfile.SYMTYPE
        link.linkname = "/etc/passwd"
        for extra in [link, tarfile.TarInfo("../outside"), tarfile.TarInfo("release/app.jar")]:
            with tempfile.TemporaryDirectory() as tmp, self.assertRaises(ValueError):
                unpack(bundle(extra), Path(tmp), Path.cwd())
        self.assertFalse(Path("outside").exists())

    def test_bootstrap_rechecks_head_and_refuses_overwrite(self):
        import shutil
        shutil.rmtree(update.ACTIVE)
        self.api.head.side_effect = [SHA, "c" * 40]
        with self.assertRaisesRegex(RuntimeError, "Superseded"):
            manage.provision(update, self.api)
        self.assertFalse(update.ACTIVE.exists())
        self.api.head.side_effect = None
        manage.provision(update, self.api)
        self.assertTrue((update.ACTIVE / "app.jar").is_file())
        self.assertEqual((update.STATE / "initial").read_text().strip(), SHA)
        with self.assertRaisesRegex(RuntimeError, "replace"):
            manage.provision(update, self.api)

    def test_snapshot_includes_execution_and_replay_state(self):
        import snapshot
        sources = {}
        def encrypt(source, command):
            target = command[-2]
            sources[target.stem] = source
            target.write_bytes(b"encrypted")
        with patch("snapshot.pipe", encrypt), patch("snapshot.subprocess.run"):
            for d in ["journal", "calendar", "spent"]:
                (update.STATE / d).mkdir()
            for d in ["journal", "calendar"]:
                with self.assertRaisesRegex(RuntimeError, "ledger"):
                    snapshot.snapshot(update.STATE, "agent_trust_test", "db", update.CERT, update.STATE)
                (update.STATE / d / "executions.jsonl").touch()
            snapshot.snapshot(update.STATE, "agent_trust_test", "db", update.CERT, update.STATE)
        self.assertIn("agent_trust_test", sources.pop("database"))
        self.assertEqual({k: v[5:] for k, v in sources.items()}, {
            "signing": ["keys", "roles", "pins", "contracts", "agents", "executors.json", "reader", "calendar-reader", "runtime.env", "client", "business.pk8", "query"],
            "merchant": ["journal"], "calendar": ["calendar"], "spent": ["spent"]})
        sums = (update.STATE / "SHA256SUMS").read_text().splitlines()
        self.assertCountEqual([row.split()[1] for row in sums], [p.name for p in update.STATE.glob("*.cms")])
