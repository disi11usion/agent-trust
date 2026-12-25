"""Run with python3 -B -m scripts.local.local_stack_test. No project DB, builds or servers."""
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch, Mock

from scripts.local.local_stack import Stack, processes, prepare_keys
from scripts.local import local_stack_control as control


class LocalStackTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.stack = Stack(Path(temp.name), test=True)
        self.stack.state.mkdir(parents=True)

    @patch.dict(os.environ, {"AGENT_TRUST_DB_PASSWORD": "sensitive", "EXECUTOR_FAULT": "fault"})
    def test_isolated_services(self):
        apps = {app.name: app for app in processes(self.stack, ui=False)}
        self.assertEqual(len(apps), 16)
        self.assertEqual(len({app.port for app in apps.values()}), 16)
        platform = apps.pop("Platform")
        trace = apps.pop("Trace")
        self.assertEqual(trace.port, self.stack.base+18)
        self.assertNotIn("DB_",str(trace.env))
        self.assertNotIn("KEY",str(trace.env))
        business = apps.pop("Business")
        self.assertEqual(business.port, self.stack.api)
        self.assertEqual(platform.port, self.stack.base + 17)
        self.assertNotIn("DB_", str(business.env))
        self.assertNotIn(str(self.stack.platform), str(business))
        self.assertIn("BUSINESS_KEY", business.env)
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

    def test_owned_cluster_stops_unless_restarted(self):
        state = {"db": ["35", "100"], "services": []}
        with patch.object(control, "database_id", side_effect=[["72", "120"], state["db"]]), \
                patch.object(control, "database") as db:
            control.stop(self.stack, state)
            db.assert_not_called()
            control.stop(self.stack, state)
            db.assert_called_once_with(self.stack, "stop")

    def test_partial_application_restore_never_generates_a_new_signer(self):
        prepare_keys(self.stack)
        keys = self.stack.identities
        for name in ("BusinessApp", "client"):
            (keys / name).rename(self.stack.state / name)
        with self.assertRaises(RuntimeError):
            prepare_keys(self.stack)
        self.assertFalse((keys / "BusinessApp").exists())
        (keys / "query").rename(self.stack.state / "query")
        with self.assertRaises(RuntimeError):
            prepare_keys(self.stack)
        self.assertFalse((keys / "client").exists())

    def test_one_time_upgrade_preserves_the_original_identities(self):
        prepare_keys(self.stack)
        keys = self.stack.identities
        for name in ("BusinessApp", "client", "query", ".apps-initialized"):
            path = keys / name
            if path.exists():
                path.rename(self.stack.state / name)
        old = {p: p.read_bytes() for p in keys.rglob("*") if p.is_file()}
        prepare_keys(self.stack)
        self.assertTrue((keys / "BusinessApp/platform.pub").is_file())
        self.assertTrue((keys / ".apps-initialized").is_file())
        self.assertEqual(old, {p: p.read_bytes() for p in old})

    def test_identities_persist_and_incomplete_keys_are_not_replaced(self):
        ledger = self.stack.state / "Calendar-executions.jsonl"
        ledger.touch()
        with self.assertRaises(RuntimeError):
            prepare_keys(self.stack)
        self.assertFalse(self.stack.identities.exists())
        ledger.unlink()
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
