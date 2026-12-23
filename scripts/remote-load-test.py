"""Exercise simultaneous remote confirmations against real loopback services and PostgreSQL."""
from legacy_runtime import use_dispatch_fixture
merchant_binary = use_dispatch_fixture()

from concurrent.futures import ThreadPoolExecutor
from http.cookiejar import CookieJar
import os
from pathlib import Path
import subprocess
import tempfile
from threading import Barrier
from urllib.request import build_opener, HTTPCookieProcessor
from uuid import UUID

from merchant_fixture import Merchant, write_failure
from restart_fixture import migration_schema
from legacy_runtime import backend, request, service
from search_fixture import agents, ports


def prepare(_):
    browser = build_opener(HTTPCookieProcessor(CookieJar()))
    submitted = request("/api/tasks", {"originalRequest": "比较三家商户，购买最低价的同款机械键盘，预算500元"}, browser)
    return str(UUID(submitted["task"]["id"])), browser


def orders(query):
    schema = query.removeprefix("?currentSchema=")
    assert schema.startswith("legacy_") and schema[7:].isalnum()
    rows = subprocess.check_output([
        "psql", "-XAtq", "-v", "ON_ERROR_STOP=1", "-h", str(Path("../.local").resolve()),
        "-p", os.getenv("AGENT_TRUST_DB_PORT", "55432"), "-U", "agent_trust", "-d", "agent_trust_test",
        "-v", "schema=" + schema], text=True,
        input='SELECT task_id, count(*) FROM :"schema".orders GROUP BY task_id;')
    return dict(line.split("|") for line in rows.splitlines())


def exercise(query):
    expected = {}
    with ThreadPoolExecutor(max_workers=32) as pool:
        for round_number in range(1, 4):
            tasks = list(pool.map(prepare, range(32)))
            start = Barrier(32, timeout=15)

            def confirm(pair):
                task, browser = pair
                start.wait()
                result = request(f"/api/tasks/{task}/confirm", dict(version=1, inputs="STANDARD"), browser)
                return bool(result.get("paymentRequestId") and result["assessment"]["decision"] == "ALLOW")

            outcomes = list(pool.map(confirm, tasks))
            expected.update((task, "1") for task, _ in tasks)
            actual = orders(query)
            print(f"Round {round_number}: {sum(outcomes)}/32 allowed with payment proposal, "
                  f"{sum(actual.get(task) == '1' for task, _ in tasks)}/32 with exactly one order")
            assert len(expected) == round_number * 32 and all(outcomes) and actual == expected


os.chdir(backend)
with migration_schema(True) as schema_query, tempfile.TemporaryDirectory() as directory:
    root, port = Path(directory), ports()
    with agents(root, port, direct=True), Merchant(root, port + 4, executable=merchant_binary) as merchant:
        with service(directory, schema_query=schema_query, search_keys=root / "pins", search_port=port):
            exercise(schema_query)
        write_failure(merchant)
