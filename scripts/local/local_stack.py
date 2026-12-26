"""Loopback development services, with a separate test identity and schema."""
from dataclasses import dataclass
from hashlib import sha256
import os
import json
from pathlib import Path
import secrets
import subprocess
import tempfile


OFFSETS = {
    "SearchAgent-A": 0, "SearchAgent-B": 1, "SearchAgent-C": 2, "Merchant": 4,
    "ComparisonAgent": 5, "PlannerAgent": 6, "OrderAgent": 7, "PaymentAgent": 12,
    "CalendarAgent": 13, "SchedulerAgent": 14, "BookingAgent": 15, "Calendar": 16,
    "Orchestrator": 8,
}
EXECUTORS = ("Merchant", "Calendar")


def api_port(root):
    name = "AGENT_TRUST_HTTP_PORT"
    if name in os.environ:
        return int(os.environ[name])
    config = root / ".env"
    if config.is_file():
        for line in config.read_text().splitlines():
            key, _, value = line.partition("=")
            if key.strip() == name:
                return int(value.partition("#")[0].strip().strip("\"'"))
    return 8080


class Stack:
    def __init__(self, root, test):
        self.root, self.test = root, test
        self.state = root / ".local" / ("stack-test" if test else "stack")
        self.identities = self.state / "identities"
        self.platform = self.identities / "Platform" if test else root / ".local/evidence-keys"
        self.base = int(os.getenv("AGENT_TRUST_BASE_PORT", "19093"))
        self.api = api_port(root)
        self.ui = int(os.getenv("AGENT_TRUST_UI_PORT", "5173"))
        if not (1024 <= self.base <= 65517 and 1024 <= self.api <= 65535 and 1024 <= self.ui < 65535):
            raise ValueError("端口超出范围")


def public_key(folder):
    return subprocess.check_output(["openssl", "pkey", "-in", folder / "platform.pk8",
                                    "-inform", "DER", "-pubout", "-outform", "DER"])


def generate(folder):
    folder.mkdir()
    subprocess.run(["openssl", "genpkey", "-algorithm", "ED25519", "-outform", "DER",
                    "-out", folder / "platform.pk8"], check=True)
    (folder / "platform.pub").write_bytes(public_key(folder))


def pin(keys, name, key):
    return keys / "pins" / name / (sha256(key).hexdigest() + ".pub")


def prepare_keys(stack):
    keys = stack.identities
    # Publish only a complete set. Never regenerate missing files in a known installation.
    if not keys.exists():
        if any(stack.state.glob("*.jsonl")) or (stack.state / "spent").exists():
            raise RuntimeError(f"已有运行数据，请先恢复 {keys}")
        if not stack.test:
            subprocess.run(["./scripts/local/init-keys.sh"], cwd=stack.root, check=True)
        with tempfile.TemporaryDirectory(dir=stack.state) as tmp:
            stage = Path(tmp) / "identities"
            stage.mkdir()
            if stack.test:
                generate(stage / "Platform")
            for name in OFFSETS:
                folder = stage / name
                generate(folder)
                key = (folder / "platform.pub").read_bytes()
                dest = pin(stage, name, key)
                dest.parent.mkdir(parents=True)
                dest.write_bytes(key)
                if name in EXECUTORS:
                    (folder / "reader").write_text(secrets.token_hex(32))
            stage.rename(keys)
    for name in ("Platform", *OFFSETS):
        folder = stack.platform if name == "Platform" else keys / name
        key = (folder / "platform.pub").read_bytes()
        if not (folder / "platform.pk8").is_file() or public_key(folder) != key:
            raise RuntimeError(f"{name} 密钥不完整，请恢复原文件")
        if name != "Platform" and pin(keys, name, key).read_bytes() != key:
            raise RuntimeError(f"{name} 密钥不匹配，请恢复原文件")
        if name in EXECUTORS and not (folder / "reader").is_file():
            raise RuntimeError(f"{name} 对账凭证缺失，请恢复原文件")


    business = keys / "BusinessApp"
    tokens = keys / "query"
    marker = keys / ".apps-initialized"
    # Only a pre-split installation can lack all three application directories.
    groups = (business, keys / "client", tokens)
    if not marker.exists() and not any(p.exists() or p.is_symlink() for p in groups):
        tokens.mkdir(mode=0o700)
        for name in ("business", "trace"):
            (tokens / name).write_text(secrets.token_hex(32))
        generate(business)
        public = public_key(business)
        dest = keys / "client/BusinessApp/keys"
        dest.mkdir(parents=True)
        (dest / (sha256(public).hexdigest()+".pub")).write_bytes(public)
    if any(p.is_symlink() or not p.is_dir() for p in groups):
        raise RuntimeError("业务端身份或查询令牌缺失，请从备份恢复")
    public = public_key(business)
    if (business / "platform.pub").read_bytes() != public or (
            keys / "client/BusinessApp/keys" / (sha256(public).hexdigest()+".pub")).read_bytes() != public:
        raise RuntimeError("业务端密钥不匹配")
    if (tokens / "business").read_bytes() == (tokens / "trace").read_bytes():
        raise RuntimeError("查询令牌必须独立")
    if not marker.exists():
        marker.touch(exist_ok=False)
    (keys / "executors.json").write_text(json.dumps([
        dict(agentId=name, host="127.0.0.1", port=stack.base + OFFSETS[name],
             tokenFile=str(keys / name / "reader")) for name in EXECUTORS]))
    contracts = Path(__file__).resolve().parents[2] / "mock-agents/contracts"
    for name in OFFSETS:
        dest = keys / "agents" / name
        for kind, raw, suffix in [
            ("keys", (keys / name / "platform.pub").read_bytes(), ".pub"),
            ("contracts", (contracts / f"{name}.json").read_bytes(), ".json"),
        ]:
            target = dest / kind / (sha256(raw).hexdigest() + suffix)
            target.parent.mkdir(parents=True, exist_ok=True)
            if not target.exists():
                target.write_bytes(raw)


@dataclass
class Process:
    name: str
    port: int
    command: list
    cwd: Path
    env: dict
    health: str = "/healthz"


def processes(stack, ui):
    root, keys, base = stack.root, stack.identities, stack.base
    evidence = base + 9
    runtime = {k: os.environ[k] for k in ("PATH", "HOME", "LANG", "JAVA_HOME", "AGENT_TRUST_DB_PORT") if k in os.environ}
    db = "agent_trust_test?currentSchema=local_stack" if stack.test else "agent_trust"
    java = [
        "java", "-jar", "target/agent-trust-0.1.0-SNAPSHOT.jar",
        "--server.address=127.0.0.1", f"--server.port={base+17}",
        f"--agenttrust.client.dir={keys / 'client'}", f"--agenttrust.query.dir={keys / 'query'}",
        "--agenttrust.evidence.enabled=true",
        f"--agenttrust.evidence.port={evidence}", f"--agenttrust.keys={stack.platform}",
        f"--agenttrust.executors.file={keys / 'executors.json'}",
        f"--agenttrust.agents.dir={keys / 'agents'}",
        "--spring.datasource.url=jdbc:postgresql://127.0.0.1:${AGENT_TRUST_DB_PORT:55432}/" + db,
    ]
    if stack.test:
        java.append("--spring.flyway.schemas=local_stack")
    yield Process("Platform", base+17, java, root / "backend", runtime, "/actuator/health")

    for name, offset in OFFSETS.items():
        port = base + offset
        folder = keys / name
        env = dict(AGENT_CONTRACT=str(root / "mock-agents/contracts" / f"{name}.json"),
                   PLATFORM_PUBLIC=str(stack.platform / "platform.pub"), EVIDENCE_PORT=str(evidence),
                   MERCHANT_PORT=str(base + OFFSETS["Merchant"]), CALENDAR_PORT=str(base + OFFSETS["Calendar"]))
        if name in EXECUTORS:
            binary = "merchant"
            env.update(EXECUTOR_ROLE=name, MERCHANT_PORT=str(port), MERCHANT_PRIVATE=str(folder / "platform.pk8"),
                       MERCHANT_READER_FILE=str(folder / "reader"), MERCHANT_JOURNAL=str(stack.state / f"{name}.jsonl"),
                       MERCHANT_LEDGER=str(stack.state / f"{name}-executions.jsonl"))
        else:
            binary = "agent"
            env.update(AGENT_PORT=str(port), AGENT_ID=name, AGENT_PRIVATE=str(folder / "platform.pk8"))
            if name == "Orchestrator":
                binary = "orchestrator"
                env.update(AGENT_BASE_PORT=str(base), AGENT_PINS=str(keys / "pins"), ORCHESTRATOR_PORT=str(port),
                           PAYMENT_AGENT_PORT=str(base + OFFSETS["PaymentAgent"]), RUN_DIR=str(stack.state / "spent"))
        yield Process(name, port, [root / "mock-agents/target/release" / binary], stack.state, env)

    def url(port):
        return f"http://127.0.0.1:{port}"
    public = dict(PATH=os.environ["PATH"], APP_ORIGIN=url(stack.ui), TRACE_ORIGIN=url(stack.ui+1), QUERY_URL=url(base+17))
    business = dict(public, APP_PORT=str(stack.api), QUERY_TOKEN=str(keys / "query/business"),
                    INTAKE_URL=url(evidence), BUSINESS_KEY=str(keys / "BusinessApp/platform.pk8"),
                    RUN_URL=url(base+8), ENTRY_AGENT="Orchestrator", RUNNER_AGENT="Orchestrator")
    yield Process("Business",stack.api,["bun","--no-env-file","server.ts"],root / "apps/business",business)
    trace = dict(public,APP_PORT=str(base+18),QUERY_TOKEN=str(keys / "query/trace"))
    yield Process("Trace",base+18,["bun","--no-env-file","server.ts"],root / "apps/trace",trace)
    if ui:
        env = dict(PATH=os.environ["PATH"],STACK_API_PORT=str(stack.api),STACK_TRACE_PORT=str(base+18))
        for offset, mode in enumerate(("business", "trace")):
            port = stack.ui + offset
            # Disposable integration stacks serve the tested build without sharing dev server locks.
            command = ["node", "node_modules/vite/bin/vite.js"]
            if stack.test and hasattr(stack, "schema"):
                command.append("preview")
            yield Process("Vite-" + mode, port, [*command, "--mode", mode,
                          "--port", str(port), "--strictPort"], root / "apps", env, "/")
