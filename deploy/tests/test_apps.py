"""Application-only upgrades must never regenerate an operator's existing identities."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


class ApplicationUpgradeTest(unittest.TestCase):
    def test_upgrade_preserves_private_state_and_refuses_partial_replacement(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            data = root / "private/rehearsal"
            (data / "keys").mkdir(parents=True)
            previous = data / "keys/platform.pub"
            previous.write_bytes(b"keep")
            (data / "runtime.env").write_text("DEMO_DATABASE=agent_trust_test\n")
            shutil.copyfile(Path(__file__).parents[1] / "host/prepare.sh", root / "prepare.sh")
            setup = ["sh", "prepare.sh", "rehearsal", "--apps-only"]
            subprocess.run(setup, cwd=root, check=True)
            self.assertEqual(previous.read_bytes(), b"keep")
            self.assertNotEqual((data / "query/trace").read_bytes(), (data / "query/business").read_bytes())
            self.assertEqual(len(list((data / "client/BusinessApp/keys").glob("*.pub"))), 1)
            saved = (data / "business.pk8").read_bytes()
            (data / "query/trace").unlink()
            self.assertNotEqual(subprocess.run(setup, cwd=root).returncode, 0)
            self.assertEqual((data / "business.pk8").read_bytes(), saved)
            self.assertFalse((data / "query/trace").exists())
