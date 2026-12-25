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
                             DEMO_HOST="localhost", DEMO_TRACE_HOST="trace.localhost", DEMO_TRACE_ORIGIN="https://trace.localhost:8443", DEMO_ORIGIN="https://localhost:8443",
                             DEMO_HTTP="8088", DEMO_HTTPS="8443", DEMO_BIND="127.0.0.1",
                             DEMO_DATABASE="agent_trust_test", DEMO_PRIVATE="./private/rehearsal",
                             DEMO_KEYS="./private/rehearsal/keys", DEMO_ADMIN_PASSWORD="a"*64,
                             DEMO_PASSWORD="b"*64)

    def test_native_templates_preserve_pins_and_scope(self):
        pinned = {'@sha256:da816670775f4c2b4e990b6b1847cf5540dcdc721a42033dd331ce7a88ba6a3b', '@sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0', '@sha256:f8f9045d6c44914ba11f543c384de341695e210d2af440c6b82a409de20a80c6', '@sha256:469c9ea410b9215eaee7976ba6c0639039b444be8e5d638f7abbada189971eb2', '@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89'}
        observed = set()
        self.assertEqual(len(engine.SERVICES), 18)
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
                if service == "api":
                    self.assertIn("AGENTTRUST_AGENTS_DIR", spec)
                    self.assertIn("AGENTTRUST_EXECUTORS_FILE", spec)
                    self.assertNotIn("AGENT_CONTRACT,", spec)
                if service in (*engine.WORKERS,"merchant","calendar","orchestrator"):
                    self.assertIn("AGENT_CONTRACT", spec)
                    self.assertIn("mountPath: /contract.json, readOnly: true", spec)
                if service in engine.WORKERS:
                    role, port = stack.IDENTITIES[service]
                    self.assertIn(f"/roles/{role}.pk8", spec)
                    self.assertIn(f'AGENT_PORT, value: "{port}"', spec)
                    sources = re.findall(r'hostPath: \{path: "([^"]+\.pk8)"\}', spec)
                    self.assertEqual(sources, [str(engine.HOST / "private/rehearsal/roles" / f"{role}.pk8")])
                    self.assertEqual(spec.count("mountPath: /secrets/own.pk8, readOnly: true"), 1)
        self.assertEqual(observed, pinned)

    def test_external_peers_are_pairwise_isolated(self):
        actors = {*engine.WORKERS, "calendar", "merchant"}
        self.assertEqual(set(engine.SERVICES), actors | {"postgres","api","orchestrator","edge","business","trace"})
        pairs = [{node for node, links in stack.NETWORKS.items() if net in links} for net in stack.LINKS]
        required = [{"postgres","api"},{"edge","business"},{"edge","trace"},{"api","business"},{"api","trace"},{"business","orchestrator"},{"edge"},{"orchestrator","api"}]
        required.extend([{actor, node} for actor in actors for node in ("api", "orchestrator")])
        required.extend([{"merchant", "searchagent-"+c} for c in "abc"])
        self.assertCountEqual(pairs,required)
        for name in actors | {"orchestrator"}:
            spec = stack.manifest(name,self.settings)
            self.assertIn('EVIDENCE_PORT, value: "19100"',spec)
            self.assertNotIn('platform.pk8',spec)
            self.assertNotIn('DEMO_PASSWORD',spec)
            self.assertNotIn('hostPort:',spec)
        for name in ("merchant","calendar"):
            spec=stack.manifest(name,self.settings)
            self.assertIn('MERCHANT_LEDGER, value: "/journal/executions.jsonl"',spec)
            self.assertIn('/roles/'+name.title()+'.pk8',spec)
        for file in ("Caddyfile","Caddyfile.origin"):
            config=(engine.BASE / "host" / file).read_text()
            self.assertRegex(config,r"@internal path [^\n]*/v1/evidence[^\n]*\s*handle @internal \{\s*respond 404")
            self.assertNotIn("rewrite * /v1/runs",config)
            for text in ("handle /api/runs {","max_size 16384","header_up -Cookie","header_up -Authorization","handle /run/*","/trace-api/*","strict-origin","/api/handoff","form-action"):
                self.assertIn(text,config)

    def test_cache_policy_is_owned_by_the_apps_only_for_pages(self):
        for file in ("Caddyfile", "Caddyfile.origin"):
            config = (engine.BASE / "host" / file).read_text()
            self.assertEqual(config.count('header_down Cache-Control "private, no-store"'), 3)
            business, trace = config.split("# Trace site")
            for block, other in [(business, "/trace-api/*"), (trace, "/api/*")]:
                self.assertIn(other, block.split("@internal path")[1])
                self.assertEqual(block.count("\n\thandle {"), 1)
                page = block.split("\n\thandle {")[1]
                self.assertNotIn("Cache-Control", page)
                for rule in ("header_up -Authorization", "header_up -Cookie", "header_down -Set-Cookie"):
                    self.assertIn(rule, page)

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

    def test_demo_scope(self):
        config = dict(self.settings, DEMO_HOST=engine.DOMAIN, DEMO_ORIGIN="https://" + engine.DOMAIN,
                      DEMO_PRIVATE="./private/demo", DEMO_KEYS="./private/demo/keys", DEMO_DATABASE="agent_trust_demo")
        del config["DEMO_HTTPS"]
        with patch("stack.DEMO", True), patch("stack.LABEL", "io.agenttrust.demo"):
            for service in engine.BUSINESS:
                spec = stack.manifest(service, config)
                self.assertNotIn("private/rehearsal", spec)
                self.assertNotIn("agent_trust_test", spec)
                self.assertNotIn("hostPort:", spec)
                self.assertIn("io.agenttrust.demo:", spec)
                self.assertEqual("mountPath: /gateway" in spec, service in {"business","trace"})
            api = stack.manifest("api", config)
            self.assertIn('SERVER_ADDRESS, value: "0.0.0.0"', api)
            self.assertNotIn("HOST_CADDY",api)
            self.assertNotIn("api-inlet",api)
            self.assertNotIn("RUN_SOCKET",stack.manifest("orchestrator",config))
            for role in ("business","trace"):
                spec=stack.manifest(role,config)
                self.assertIn("https://"+engine.DOMAIN,spec)
                self.assertNotIn("platform.pk8",spec)
                self.assertNotIn("DB_PASSWORD",spec)
                self.assertNotIn("postgres",spec)
                self.assertIn("query/"+role,spec)
                self.assertEqual("RUN_URL" in spec,role=="business")
                self.assertEqual(".pk8" in spec,role=="business")
                self.assertIn("APP_SOCKET",spec)
                self.assertIn("/release/"+role,spec)

    def test_origin_only_trusts_proxy_and_never_forwards_a_client_override(self):
        config = (engine.BASE / "host/Caddyfile.origin").read_text()
        self.assertIn("@untrusted not remote_ip 127.0.0.1", config)
        self.assertIn("respond @untrusted 403", config)
        self.assertIn("reverse_proxy unix//srv/agent-trust/run/business.sock", config)
        self.assertIn("strict_sni_host on", config)
        self.assertIn("header_up X-Demo-Client {http.request.header.CF-Connecting-IP}", config)
        self.assertIn("respond @missing 403", config)
