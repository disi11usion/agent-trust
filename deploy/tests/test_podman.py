"""Exercise native rehearsal boundaries without reading a real environment file."""
import os
from pathlib import Path
import re
import tempfile
import unittest
from unittest.mock import patch

import stack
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
        pinned = {'@sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0', '@sha256:f8f9045d6c44914ba11f543c384de341695e210d2af440c6b82a409de20a80c6', '@sha256:469c9ea410b9215eaee7976ba6c0639039b444be8e5d638f7abbada189971eb2', '@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89'}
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


    def test_native_volume_owner(self):
        with patch("stack.output", return_value=""), patch("stack.run") as run, patch("stack.launch"):
            stack.up()
            run.assert_any_call("volume", "create", "--uid", "999", "--gid", "999", "--label", engine.OWNER, engine.VOLUME)

    def test_demo_scope(self):
        config = dict(self.settings, DEMO_HOST=engine.DOMAIN, DEMO_ORIGIN="https://" + engine.DOMAIN,
                      DEMO_PRIVATE="./private/demo", DEMO_KEYS="./private/demo/keys", DEMO_DATABASE="agent_trust_demo")
        del config["DEMO_HTTPS"]
        with patch("stack.DEMO", True), patch("stack.LABEL", "io.agenttrust.demo"):
            for service in engine.SERVICES:
                spec = stack.manifest(service, config)
                self.assertNotIn("private/rehearsal", spec)
                self.assertNotIn("agent_trust_test", spec)
                self.assertIn("io.agenttrust.demo:", spec)
            self.assertIn("agent_trust_demo", stack.manifest("postgres", config))

            edge = stack.manifest("edge", config)
            self.assertNotIn("8443", edge)
            self.assertIn('hostIP: "127.0.0.1", hostPort: 8088', edge)
            self.assertIn("Caddyfile.origin", edge)
            self.assertIn("https://" + engine.DOMAIN, stack.manifest("api", config))

    def test_origin_boundary(self):
        config = (engine.BASE / "host/Caddyfile.origin").read_text()
        for rule in ("auto_https off", "http://" + engine.DOMAIN, "respond @missing 403",
                     "header_up X-Demo-Client {http.request.header.CF-Connecting-IP}",
                     "private, no-store", "respond 404", "max_size 32768"):
            self.assertIn(rule, config)

    def test_origin_only_trusts_proxy_and_never_forwards_a_client_override(self):
        config = (engine.BASE / "host/agent-trust.conf").read_text()
        self.assertEqual(config.count("if ($agenttrust_proxy = 0) { return 444; }"), 2)
        self.assertIn('proxy_set_header X-Demo-Client "";', config)
        self.assertIn('proxy_pass http://127.0.0.1:8088;', config)
        self.assertIn('ssl_reject_handshake on;', config)

    def test_version_mismatch_fails_closed(self):
        with patch("sys.platform", "linux"), patch.dict(os.environ, {}, clear=True), \
                patch.object(engine, "output", side_effect=["podman version 6.2.1", "4.9.3"]):
            with self.assertRaisesRegex(RuntimeError, "6.2.1"):
                engine.configure()

    def test_linux_requires_a_fresh_success_even_if_cached_healthy(self):
        from subprocess import CompletedProcess
        with patch("sys.platform", "linux"), patch.object(engine, "container", return_value="owned"), \
                patch.object(engine, "output", return_value="api running healthy"), patch("time.sleep"), \
                patch("subprocess.run", side_effect=[CompletedProcess([], 1), CompletedProcess([], 0)]) as run:
            engine.wait("api")
            self.assertEqual(run.call_count, 2)
            self.assertEqual(run.call_args.args[0], ["podman", "healthcheck", "run", "owned"])

    def test_origin_renewal_and_detached_monitors(self):
        config = (engine.BASE / "host/agent-trust.conf").read_text()
        self.assertIn("location ^~ /.well-known/acme-challenge/", config)
        self.assertIn("location / { return 308 https://agenttrust.qifanwu.me$request_uri; }", config)
        for task in ("backup", "pull"):
            unit = (engine.BASE / f"pull/agent-trust-{task}.service").read_text()
            self.assertIn("KillMode=process", unit.splitlines())
