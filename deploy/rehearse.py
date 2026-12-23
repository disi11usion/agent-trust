"""Run one local Podman check, or the full rehearsal in dependency order."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import time

from rehearsal import backup, faults
from rehearsal.probes import (complete, confirm, connect, dispatch, history, ledgers, memory, request, restart,
                              review, sql, submit, topology, verify_rows, wait_run)


def https():
    connect()
    restart()
    assert b"AgentTrust" in request("/")
    for path in ("/actuator/health", "/v1/evidence/calls", "/run/v1/evidence/calls"):
        request(path, status=404)
    for path, limit in (("/api/tasks", 32768), ("/run/v1/runs", 16384)):
        request(path, {}, origin="https://wrong.invalid", status=403)
        request(path, {"originalRequest": "a" * limit}, status=413)
    request("/run/v1/runs", {}, status=415, extra={"Content-Type": "text/plain"})
    request("/run/v1/runs", {}, status=401)
    task, owner = submit()
    other, visitor = submit()
    assert [v["id"] for v in request("/api/tasks", cookie=visitor)] == [other]
    request(f"/api/tasks/{task}/graph", cookie=visitor, status=404)
    purchase = complete(task, owner, visitor=visitor)
    payment = purchase[2][1]
    request(f"/api/events/{payment}/analysis", {}, owner)
    booking = complete(*submit(True), meeting=True)
    meeting, attendee, (book,) = booking
    before = history(*purchase), history(*booking)
    journal = ledgers()
    dispatch(confirm(other, visitor, "WRONG_CHOICE"))
    denied = wait_run(other, visitor)["run"]
    assert denied["outcome"] == "COMPLETED" and not denied.get("paymentRequestId")
    keep = denied["requestId"]
    refusal = review(keep, visitor, denied=True)
    verify_rows(other, 0)
    assert ledgers() == journal
    print("PASS HTTPS origin, size, private routes, secure sessions, isolation, payment replay, denial and booking")
    restart()
    assert (history(*purchase), history(*booking)) == before

    def read(_):
        start = time.perf_counter()
        assert review(payment, owner) == before[0][1]
        return (time.perf_counter() - start) * 1000

    with ThreadPoolExecutor(max_workers=8) as pool:
        times = sorted(pool.map(read, range(24)))
    print(f"PASS restart, 24 reads / 8 workers, local HTTPS median {(times[11]+times[12])/2:.1f} ms")
    # Exercise the creation window without trusting client-supplied proxy headers.
    if time.time() % 60 > 55:
        time.sleep(6)
    for index in range(5):
        request("/api/tasks", {"originalRequest": "比较两家商户，购买最低价的同款机械键盘，预算500元"},
                extra={"X-Demo-Client": f"192.0.2.{index}"})
    request("/api/tasks", {}, status=429, extra={"X-Demo-Client": "192.0.2.9"})
    sql(f"UPDATE tasks SET created_at=now()-interval '25 hours' WHERE id IN ('{task}','{meeting}')")
    print(sql("EXPLAIN (ANALYZE, BUFFERS) SELECT id FROM tasks WHERE created_at < now()-interval '24 hours' "
              "ORDER BY created_at,id LIMIT 100 FOR UPDATE SKIP LOCKED"))
    restart()
    for _ in range(20):
        if sql(f"SELECT count(*) FROM tasks WHERE id IN ('{task}','{meeting}')") == "0":
            break
        time.sleep(1)
    else:
        raise RuntimeError("Expiry failed")
    request(f"/api/events/{payment}/trace-report", cookie=owner, status=404)
    request(f"/api/events/{book}/trace-report", cookie=attendee, status=404)
    assert review(keep, visitor, denied=True) == refusal
    assert ledgers() == journal
    print("PASS spoof-resistant quota, full expiry of two domains, retained signed task")


def inspect():
    memory(topology())


def main():
    checks = {"https": https, "inspect": inspect, "faults": faults.run,
              "rollback": faults.rollback, "backup": backup.run}
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", nargs="?", default="https", choices=[*checks, "all"])
    action = parser.parse_args().action
    if action == "all":
        # The fault checks already inspect the topology and sample memory.
        for check in (https, faults.run, faults.rollback, backup.run):
            check()
    else:
        checks[action]()


if __name__ == "__main__":
    main()
