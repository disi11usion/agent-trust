"""A healthy static shell must not hide an unavailable query service."""
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import update


class ApplicationHealthTest(unittest.TestCase):
    def test_both_apps_must_query_the_platform_before_acceptance(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(update, "ACTIVE", Path(tmp)):
            for role in ("business", "trace"):
                dist = update.ACTIVE / role / "dist"
                dist.mkdir(parents=True)
                (dist / "index.html").write_bytes(b"AgentTrust")
            for failed in ("/api/agents", "/trace-api/agents", None):
                paths = []

                def fetch(args):
                    host, _, suffix = args[-1].removeprefix("https://").partition("/")
                    path = "/" + suffix
                    if path != "/":
                        self.assertEqual(host, update.engine.TRACE_DOMAIN if path.startswith("/trace-api") else update.HOST)
                    else:
                        path = host
                    paths.append(path)
                    if path == failed:
                        raise subprocess.CalledProcessError(22, "curl")
                    if path == "/api/tasks":
                        return b"[]"
                    if path.endswith("/agents"):
                        return b'[{"agentId":"A"}]'
                    return b"AgentTrust"

                with self.subTest(failed=failed), patch("update.subprocess.check_output", side_effect=fetch):
                    if failed:
                        with self.assertRaises(subprocess.CalledProcessError):
                            update.health()
                    else:
                        update.health()
                        self.assertCountEqual(paths, [update.HOST, update.engine.TRACE_DOMAIN, "/api/tasks",
                                                      "/api/agents", "/trace-api/agents"])

    def test_broken_trace_query_rolls_back_a_candidate_with_valid_pages(self):
        from contextlib import chdir
        from zipfile import ZipFile

        with tempfile.TemporaryDirectory() as tmp, chdir(tmp):
            update.STATE.mkdir(parents=True)
            candidate = Path("candidate")
            for root in (update.ACTIVE, candidate):
                for app in ("business", "trace"):
                    dist = root / app / "dist"
                    dist.mkdir(parents=True)
                    (dist / "index.html").write_bytes(b"AgentTrust")
                with ZipFile(root / "app.jar", "w") as jar:
                    jar.writestr("BOOT-INF/classes/db/migration/V1.sql", "same")
            (candidate / "broken-query").touch()

            def fetch(args):
                if args[-1].endswith("/trace-api/agents") and (update.ACTIVE / "broken-query").exists():
                    raise subprocess.CalledProcessError(22, "curl")
                if args[-1].endswith("/agents"):
                    return b'[{"agentId":"A"}]'
                return b"[]" if args[-1].endswith("/api/tasks") else b"AgentTrust"

            with patch("update.subprocess.check_output", side_effect=fetch), patch("stack.recreate") as recreate:
                with self.assertRaisesRegex(RuntimeError, "Restored"):
                    update.activate(candidate, "bad-query", True)
                self.assertEqual(recreate.call_count, 2)
            self.assertTrue((candidate / "broken-query").is_file())
            self.assertFalse((update.ACTIVE / "broken-query").exists())
            self.assertEqual(update.FAILED.read_text().strip(), "bad-query")
            self.assertFalse(update.PENDING.exists())
