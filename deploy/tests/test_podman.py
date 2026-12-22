"""Exercise native rehearsal boundaries without reading a real environment file."""
import os
from pathlib import Path
import re
import tempfile
import unittest
from unittest.mock import patch

import local as stack
from rehearsal import runtime as engine


class PodmanTest(unittest.TestCase):
    def setUp(self):
        self.settings = dict(DEMO_UID=str(os.getuid()), DEMO_GID=str(os.getgid()),
                             DEMO_HOST="localhost", DEMO_ORIGIN="https://localhost:8443",
                             DEMO_HTTP="8088", DEMO_HTTPS="8443", DEMO_BIND="127.0.0.1",
                             DEMO_DATABASE="agent_trust_test", DEMO_PRIVATE="./private/rehearsal",
                             DEMO_KEYS="./private/rehearsal/keys", DEMO_ADMIN_PASSWORD="a"*64,
                             DEMO_PASSWORD="b"*64)

    def test_native_templates_preserve_pins_and_scope(self):
        pinned = set(re.findall(r"@sha256:[a-f0-9]{64}", (engine.BASE / "host/compose.yaml").read_text()))
        observed = set()
        self.assertEqual(len(engine.SERVICES), 14)
        for service in engine.SERVICES:
            with self.subTest(service=service), patch.object(stack, "run") as invoke:
                stack.play(service, self.settings)
                args, options = invoke.call_args
                self.assertEqual(args[:2], ("kube", "play"))
                self.assertEqual(args[-1], "-")
                spec = options["input"]
                self.assertNotIn("${", spec)
                self.assertIn("kind: Pod", spec)
                self.assertIn("readOnlyRootFilesystem: true", spec)
                self.assertIn("allowPrivilegeEscalation: false", spec)
                self.assertEqual("hostPort:" in spec, service == "edge")
                self.assertEqual(self.settings["DEMO_PASSWORD"] in spec, service in {"api", "postgres"})
                self.assertEqual(self.settings["DEMO_ADMIN_PASSWORD"] in spec, service == "postgres")
                for field in ("DEMO_PASSWORD", "DEMO_ADMIN_PASSWORD"):
                    self.assertNotIn(self.settings[field], " ".join(args))
                pin, = re.findall(r"@sha256:[a-f0-9]{64}", spec)
                observed.add(pin)
                if service in engine.WORKERS:
                    role, port = stack.IDENTITIES[service]
                    self.assertIn(f"/roles/{role}.pk8", spec)
                    self.assertIn(f'AGENT_PORT, value: "{port}"', spec)
                    sources = re.findall(r'hostPath: \{path: "([^"]+\.pk8)"\}', spec)
                    self.assertEqual(sources, [str(engine.HOST / "private/rehearsal/roles" / f"{role}.pk8")])
                    self.assertEqual(spec.count("mountPath: /secrets/own.pk8, readOnly: true"), 1)
        self.assertEqual(observed, pinned)

    def test_private_networks_and_alias(self):
        self.assertEqual(len(stack.LINKS), 17)
        for net, expected in {"data": {"api", "postgres"}, "audit": {"merchant", "api"},
                              "edge": {"edge"}, "api": {"edge", "api"}}.items():
            self.assertEqual({s for s, links in stack.NETWORKS.items() if net in links}, expected)
        with patch.object(stack, "run") as invoke:
            stack.play("api", self.settings)
            self.assertIn(engine.PROJECT + "_api:alias=api,alias=api-inlet", invoke.call_args.args)

    def test_reject_changed_local_scope_and_duplicate_keys(self):
        with tempfile.TemporaryDirectory() as directory:
            env = Path(directory) / "runtime.env"
            with patch.object(engine, "ENV", env):
                text = "".join(f"{key}={value}\n" for key, value in self.settings.items())
                env.write_text(text)
                self.assertEqual(engine.settings(), self.settings)
                for wrong in [text.replace("agent_trust_test", "other"), text.replace("127.0.0.1", "0.0.0.0"),
                              text + "DEMO_UID=0\n", text.replace("./private/rehearsal", "../outside")]:
                    env.write_text(wrong)
                    with self.assertRaises(RuntimeError):
                        engine.settings()

    def test_reject_remote_and_foreign_containers(self):
        for variable in ("CONTAINER_HOST", "CONTAINER_CONNECTION"):
            with patch.dict(os.environ, {variable: "ssh://remote.invalid"}), patch.object(engine, "output") as cli:
                with self.assertRaises(RuntimeError):
                    engine.configure()
                cli.assert_not_called()
        with patch.object(engine, "output", return_value="id another-checkout"):
            with self.assertRaises(RuntimeError):
                engine.container("api")

    def test_cleanup_skips_other_projects_and_preserves_database_volume(self):
        with patch.object(stack, "owned", side_effect=[["foreign"], [], [], [], []]), patch.object(stack, "run") as cli:
            stack.down()
            cli.assert_not_called()
