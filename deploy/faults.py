"""Inject faults only into the local DIST-46 stack; always restore the affected service or link."""
from concurrent.futures import ThreadPoolExecutor
from inspect_stack import topology, memory
from rehearsal_engine import PROJECT, infra, run as podman, start, stop
from rehearse import connect, restart, request, submit, confirm, sql, verify_quotes


def verify_blocked(name, expected):
    task, owner = submit()
    result = confirm(task, owner)
    graph = request(f"/api/tasks/{task}/graph", cookie=owner)
    errors = [e for e in graph["events"] if e["eventType"] == "FAILURE"]
    assert errors and not result.get("paymentRequestId"), name
    assert {e["agentId"] for e in errors} == expected, errors
    assert not any(e["eventType"] == "EXEC_RESULT" for e in graph["events"])
    assert sql(f"SELECT (SELECT count(*) FROM orders WHERE task_id='{task}'), "
               f"(SELECT count(*) FROM mock_payments WHERE task_id='{task}')") == "0|0"
    print("PASS", name, [e["agentId"] for e in errors], "no order or payment")


def stopped(name):
    stop(name)
    try:
        verify_blocked(name, {"ComparisonAgent"} if name == "comparisonagent" else {"SearchAgent-A", "SearchAgent-B"})
    finally:
        start(name)


def disconnected():
    target = infra("searchagent-b")
    network = PROJECT + "_searchagent-b"
    podman("network", "disconnect", network, target)
    try:
        verify_blocked("network partition B", {"SearchAgent-B"})
    finally:
        podman("network", "connect", "--alias", "searchagent-b", network, target)


def run():
    connect()
    restart()
    task, owner = submit()
    outcome = confirm(task, owner)
    assert outcome["paymentRequestId"]
    report = "/api/events/" + outcome["eventId"] + "/trace-report"
    before = request(report, cookie=owner)
    assert before["execution"]["status"] == "COMMITTED"
    meeting, attendee = submit(True)
    assert confirm(meeting, attendee)["receipt"]
    services = topology()

    def read(_):
        assert request(report, cookie=owner) == before

    with ThreadPoolExecutor(max_workers=8) as pool:
        list(pool.map(read, range(24)))
    memory(services)
    stopped("comparisonagent")
    stopped("merchant")
    disconnected()
    restart()
    assert request(report, cookie=owner) == before
    assert confirm(task, owner) == dict(outcome, replay=True)
    assert sql(f"SELECT count(*) FROM orders WHERE task_id='{task}'") == "1"
    assert sql(f"SELECT count(*) FROM mock_payments WHERE task_id='{task}'") == "0"
    verify_quotes(task, owner)
    recovered, token = submit()
    assert confirm(recovered, token)["paymentRequestId"]
    print("PASS platform restart, original receipt, merchant journal and new order after reconnect")


if __name__ == "__main__":
    run()
