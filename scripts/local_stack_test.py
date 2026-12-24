"""Run with python3 -B scripts/local_stack_test.py. No project DB, builds or servers."""
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch, Mock

from local_stack import Stack, processes, prepare_keys
import local_stack_control as control


class LocalStackTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.stack = Stack(Path(temp.name), test=True)
        self.stack.state.mkdir(parents=True)

    @patch.dict(os.environ, {"AGENT_TRUST_DB_PASSWORD": "sensitive", "EXECUTOR_FAULT": "fault"})
    def test_isolated_services(self):
        apps = {app.name: app for app in processes(self.stack, ui=False)}
        self.assertEqual(len(apps), 14)
        self.assertEqual(len({app.port for app in apps.values()}), 14)
        platform = apps.pop("Platform")
        self.assertIn("--agenttrust.evidence.enabled=true", platform.command)
        self.assertTrue(any("/agent_trust_test?currentSchema=local_stack" in a for a in platform.command))
        for app in apps.values():
            self.assertNotIn("AGENT_TRUST_DB_PASSWORD", app.env)
            self.assertNotIn("EXECUTOR_FAULT", app.env)
            self.assertEqual(app.env["EVIDENCE_PORT"], str(self.stack.base + 9))
        for role, offset in (("CalendarAgent", 13), ("SchedulerAgent", 14),
                             ("BookingAgent", 15), ("Calendar", 16)):
            self.assertEqual(apps[role].port, self.stack.base + offset)
        calendar, merchant = apps["Calendar"], apps["Merchant"]
        self.assertEqual(calendar.command, merchant.command)
        self.assertEqual(calendar.env["EXECUTOR_ROLE"], "Calendar")
        for key in ("MERCHANT_PRIVATE", "MERCHANT_LEDGER", "MERCHANT_JOURNAL", "MERCHANT_READER_FILE"):
            self.assertNotEqual(calendar.env[key], merchant.env[key])
        self.assertIn("--agenttrust.executors.file=" + str(self.stack.identities / "executors.json"), platform.command)
        for name, app in apps.items():
            self.assertEqual(Path(app.env["AGENT_CONTRACT"]).name, name + ".json")

    def test_stale_pid_and_preexisting_database_are_left_alone(self):
        state = {"services": [{"pid": 15, "id": "old", "name": "Platform"}], "db": None}
        with patch.object(control, "identity", return_value="different"), patch("os.kill") as kill, \
                patch.object(control, "database") as db:
            control.stop(self.stack, state)
            kill.assert_not_called()
            db.assert_not_called()

    def test_failed_start_stops_child_but_leaves_database(self):
        proc = Mock(pid=1234)
        proc.poll.return_value = None
        with patch.object(control, "database_id", return_value="existing"), \
                patch.object(control, "database") as db, patch.object(control, "identity", return_value="child"), \
                patch.object(control, "healthy", side_effect=RuntimeError("probe")), \
                patch.object(control.subprocess, "Popen", return_value=proc):
            with self.assertRaisesRegex(RuntimeError, "probe"):
                control.start(self.stack, list(processes(self.stack, ui=False)))
            proc.terminate.assert_called_once()
            db.assert_called_once_with(self.stack, "start")

    @patch.dict(os.environ)
    def test_development_port_and_original_platform(self):
        os.environ.pop("AGENT_TRUST_HTTP_PORT", None)
        (self.stack.root / ".env").write_text("AGENT_TRUST_HTTP_PORT=17890\n")
        dev = Stack(self.stack.root, test=False)
        self.assertEqual(dev.api, 17890)
        self.assertEqual(dev.platform, self.stack.root / ".local/evidence-keys")
        self.assertNotEqual(dev.identities, self.stack.identities)
        self.assertEqual(next(processes(dev, ui=True)).port, dev.api)

    def test_owned_cluster_stops_unless_restarted(self):
        state = {"db": ["35", "100"], "services": []}
        with patch.object(control, "database_id", side_effect=[["72", "120"], state["db"]]), \
                patch.object(control, "database") as db:
            control.stop(self.stack, state)
            db.assert_not_called()
            control.stop(self.stack, state)
            db.assert_called_once_with(self.stack, "stop")

    def test_missing_identity_directory_with_existing_ledger_is_not_recreated(self):
        (self.stack.state / "Calendar-executions.jsonl").touch()
        with self.assertRaises(RuntimeError):
            prepare_keys(self.stack)
        self.assertFalse(self.stack.identities.exists())

    def test_proxy_targets(self):
        apps = {app.name: app for app in processes(self.stack, ui=True)}
        self.assertEqual(apps["Vite"].env["STACK_API_PORT"], str(apps["Platform"].port))
        self.assertEqual(apps["Vite"].env["STACK_RUN_PORT"], str(apps["Orchestrator"].port))

    def test_identities_persist_and_incomplete_keys_are_not_replaced(self):
        prepare_keys(self.stack)
        keys = self.stack.identities
        files = {p: p.read_bytes() for p in keys.rglob("*") if p.is_file()}
        prepare_keys(self.stack)
        self.assertEqual(files, {p: p.read_bytes() for p in keys.rglob("*") if p.is_file()})
        private = keys / "Calendar/platform.pk8"
        private.unlink()
        with self.assertRaises((OSError, RuntimeError)):
            prepare_keys(self.stack)
        self.assertFalse(private.exists())


if __name__ == "__main__":
    unittest.main()
