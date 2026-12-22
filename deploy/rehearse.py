"""Run one local Podman check, or the full rehearsal in dependency order."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import time

from rehearsal import backup, faults
from rehearsal.probes import connect, confirm, memory, request, restart, sql, submit, topology, verify_quotes


def https():
    connect()
    restart()
    assert b"AgentTrust" in request("/")
    request("/actuator/health", status=404)
    request("/api/tasks", {}, origin="https://wrong.invalid", status=403)
    request("/api/tasks", {"originalRequest": "a" * 40000}, status=413)
    task, owner = submit()
    other, visitor = submit()
    assert [v["id"] for v in request("/api/tasks", cookie=visitor)] == [other]
    request(f"/api/tasks/{task}/graph", cookie=visitor, status=404)
    payment = confirm(task, owner)["paymentRequestId"]
    verify_quotes(task, owner)
    action = f"/api/events/{payment}/execute"
    report = f"/api/events/{payment}/trace-report"
    request(action, {}, visitor, status=404)
    receipt = request(action, {}, owner)["receipt"]
    assert request(action, {}, owner)["replay"]
    request(f"/api/events/{payment}/analysis", {}, owner)
    assert request(report, cookie=owner)["execution"]["resource"] == receipt
    denied = confirm(other, visitor, "WRONG_CHOICE")
    keep = f"/api/events/{denied['eventId']}/trace-report"
    assert request(keep, cookie=visitor)["historicalAssessment"]["decision"] == "DENY"
    meeting, attendee = submit(True)
    assert confirm(meeting, attendee)["receipt"]
    assert sql("SELECT count(*) FROM agent_exchanges WHERE response IS NOT NULL") != "0"
    assert sql(f"SELECT count(*) FROM meeting_bookings WHERE task_id='{meeting}'") == "1"
    print("PASS HTTPS, origin, size, secure sessions, isolation, payment replay, denial and booking")
    restart()
    assert request(report, cookie=owner)["execution"]["resource"] == receipt

    def read(_):
        start = time.perf_counter()
        review = request(report, cookie=owner)
        assert review["recordedDecisionStatus"] == "VERIFIED"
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
    request(report, cookie=owner, status=404)
    assert request(keep, cookie=visitor)["recordedDecisionStatus"] == "VERIFIED"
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
