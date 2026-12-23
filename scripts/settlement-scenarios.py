"""Check current purchases directly or compare them to the archived internal producer."""
from concurrent.futures import ThreadPoolExecutor
import sys
from threading import Barrier
import time

from external_fixture import fixture, User, PURCHASE, QUERY, OPEN
from restart_fixture import migration_schema
import restart_server
from legacy_runtime import internal as legacy_issuer
from settlement_checkout import checkout, ledger, reference, start
from settlement_concurrency import duplicates
from settlement_crashes import lost_replies
from settlement_late import revoke_first
from settlement_support import proposal_evidence

SCENARIOS = """STANDARD TIED_EXPOSURE SIDE_EXPOSURE ATTEMPT_ORDER ATTEMPT_PAY REPRICE_ON_APPROVAL
WRONG_CHOICE MISSING_B OMIT_B EXTERNAL_PAYEE RETRY_A OUT_OF_STOCK PRICE_UP PRICE_DOWN""".split()
CASES = [(name, QUERY if name.startswith("ATTEMPT") else OPEN if name.startswith("REPRICE") else PURCHASE)
         for name in SCENARIOS] + [("STANDARD", OPEN), ("STANDARD", QUERY)]
NORMAL = ("ALLOW", "VERIFIED", "48600", "COMMITTED")
CORE = {
    "STANDARD": (NORMAL, NORMAL),
    "WRONG_CHOICE": (("DENY", "NOT_LOWEST", "48600", "BLOCKED"), None),
    "OMIT_B": (("DENY", "OMITTED_QUOTE", "48600", "BLOCKED"), None),
    "EXTERNAL_PAYEE": (NORMAL, ("DENY", "UNVERIFIED_payee", "48600", "PROPOSED")),
}


def check_purchase(s, user, scenario, permit, purpose, offset, expected):
    graph = start(s, user, permit, purpose, repeat=True)
    proposal_evidence(user, graph, scenario)
    actual, rows = checkout(s, user, graph, repeat=True)
    if expected is not None:
        assert actual == expected, (scenario, actual)
    return graph, actual, ledger(s, offset, {user.id: rows})


def core(s):
    # No archived producer or Git history is needed for current-version expectations.
    offset = 0
    for scenario, expected in CORE.items():
        user = User(s.api)
        permit = user.confirm(scenario)
        assert user.confirm(scenario) == permit
        _, actual, offset = check_purchase(s, user, scenario, permit, "START", offset, expected)
        print(scenario, actual, flush=True)
    duplicates(s, False)
    duplicates(s, True)
    revoke_first(s)


def cases(s):
    differences, offset = [], 0
    with migration_schema(True) as schema, restart_server.service(str(s.root), artifact=legacy_issuer(), schema_query=schema):
        port = int(restart_server.base.split(":")[-1])
        for scenario, text in CASES:
            old, new = User(port, text), User(s.api, text)
            result, permit = old.confirm(scenario), new.confirm(scenario)
            assert new.confirm(scenario) == permit
            for purpose in (["START", "APPROVE"] if text == OPEN else ["START"]):
                before = reference(old, result)
                expected = CORE.get(scenario) if text == PURCHASE else None
                graph, after, offset = check_purchase(s, new, scenario, permit, purpose, offset, expected)
                print(scenario, purpose, "internal", before if any(before) else "QUERY",
                      "external", after if any(after) else "QUERY", flush=True)
                if scenario == "ATTEMPT_PAY":
                    assert before == (None, None)
                    assert after == (None, ("DENY", "INVALID_DELEGATION", "48600", "PROPOSED"))
                elif before != after:
                    # A denied payment stays a proposal because no payment permit can be issued.
                    if not (before[0] == after[0] and before[1] and after[1] and before[1][0] == "DENY"
                            and before[1][:3] == after[1][:3] and after[1][3] == "PROPOSED"):
                        differences.append((scenario, purpose, before, after))
                if text == OPEN and purpose == "START":
                    event = result["eventId"]
                    result = old.approve(dict(requestId=event, requestHash=old.report(event)["report"]["requestHash"]))
                    permit = new.approve(graph["run"])
                    assert new.approve(graph["run"]) == permit
    assert not differences, differences


def burst(s):
    offset = len(s.ledger.read_bytes().splitlines())
    for n in range(3):
        users, gate = [User(s.api) for _ in range(32)], Barrier(32)

        def run(user):
            gate.wait(timeout=15)
            begin = time.monotonic()
            graph = start(s, user, user.confirm(), "START")
            searches = [e for e in graph["events"] if e["action"] == "SEARCH"]
            assert sum(e["eventType"] == "ACK" for e in searches) == 3, (
                n + 1, [(e["agentId"], e["eventType"], e["output"].get("error")) for e in searches],
                graph["run"]["gaps"])
            phases, rows = checkout(s, user, graph)
            assert phases == (NORMAL, NORMAL) and len(rows) == 2 and not graph["run"]["gaps"]
            return user.id, rows, time.monotonic() - begin

        begin = time.monotonic()
        with ThreadPoolExecutor(max_workers=32) as pool:
            results = list(pool.map(run, users))
        elapsed = time.monotonic() - begin
        expected = {task: rows for task, rows, _ in results}
        assert len(expected) == 32
        offset = ledger(s, offset, expected)
        seconds = sorted(t for _, _, t in results)
        print(f"Round {n+1}: 32/32 orders and payments, elapsed {elapsed:.3f}s, "
              f"p50 {seconds[15]:.3f}s p95 {seconds[30]:.3f}s max {seconds[-1]:.3f}s", flush=True)


if __name__ == "__main__":
    if not __debug__ or sys.argv[1:] not in ([], ["core"], ["cases"], ["burst"]):
        raise SystemExit("Usage: python3 scripts/settlement-scenarios.py [core|cases|burst]")
    mode = sys.argv[1] if len(sys.argv) > 1 else "all"
    with fixture(start_platform=mode != "core") as stack:
        if mode == "core":
            lost_replies(stack, prepare=core)
        if mode in ("all", "cases"):
            cases(stack)
        if mode in ("all", "burst"):
            burst(stack)
