"""Check the actual containers without printing their environment or secrets."""
from concurrent.futures import ThreadPoolExecutor
import json
from pathlib import Path
from rehearsal_engine import PROJECT, SERVICES, guard, output, container, infra, name as container_name, owned, pod

ROLES = ("SearchAgent-A", "SearchAgent-B", "SearchAgent-C", "ComparisonAgent", "PlannerAgent",
         "OrderAgent", "PaymentAgent", "SchedulerAgent", "BookingAgent", "CalendarAgent", "Merchant")
FIELDS = ('{{.Config.User}} {{.HostConfig.ReadonlyRootfs}} {{.HostConfig.Memory}} '
          '{{.State.Health.Status}} {{json .HostConfig.PortBindings}}')


def topology():
    guard()
    names = {r.lower(): r for r in ROLES}
    services = set(SERVICES)
    assert set(owned("container")) == {container_name(s) for s in services}
    assert set(owned("pod")) == {pod(s) for s in services}
    assert services == {*names, "postgres", "edge", "api"}
    members, limits = {}, 0
    for name in sorted(services):
        identity = container(name)
        user, readonly, limit, status, ports = output("inspect", "-f", FIELDS, identity).split(" ", 4)
        assert int(user.split(":")[0]) > 0 and readonly == "true" and int(limit) > 0 and status == "healthy", name
        limits += int(limit)
        assert not json.loads(ports), name
        network_owner = infra(name)
        bindings = json.loads(output("inspect", "-f", "{{json .HostConfig.PortBindings}}", network_owner))
        if name != "edge":
            assert not bindings, name
        else:
            assert set(bindings) == {"80/tcp", "443/tcp"}
            assert bindings == {"80/tcp": [{"HostIp": "127.0.0.1", "HostPort": "8088"}],
                                "443/tcp": [{"HostIp": "127.0.0.1", "HostPort": "8443"}]}
        mounted = json.loads(output("inspect", "-f", "{{json .Mounts}}", identity))
        if name in names:
            files = {m["Destination"]: m for m in mounted}
            role = names[name]
            expected = {"/app/agent", "/keys/platform.pub", "/secrets/own.pk8"}
            if name == "merchant":
                expected = {"/app/merchant", "/keys/platform.pub", "/secrets/own.pk8", "/secrets/reader", "/journal"}
            assert set(files) == expected, name
            assert Path(files["/secrets/own.pk8"]["Source"]).name == role + ".pk8"
            assert all(m["RW"] == (path == "/journal") for path, m in files.items())
        networks = json.loads(output("inspect", "-f", "{{json .NetworkSettings.Networks}}", network_owner))
        for network in networks:
            assert network.startswith(PROJECT + "_")
            members.setdefault(network[len(PROJECT)+1:], set()).add(name)
    expected = {"api": {"api", "edge"}, "edge": {"edge"}, "data": {"api", "postgres"}, "audit": {"api", "merchant"}}
    for role in names:
        if role != "merchant":
            expected[role] = {"api", role}
    for i, suffix in enumerate("abc"):
        expected["quote"+str(i)] = {"merchant", "searchagent-"+suffix}
    assert members == expected, members
    assert set(owned("network")) == {PROJECT + "_" + net for net in expected}
    for name in members:
        if name != "edge":
            assert output("network", "inspect", "-f", "{{.Internal}}", PROJECT+"_"+name) == "true"
    assert limits <= 3072 * 1024**2
    print(f"PASS {len(services)} healthy non-root read-only application containers, isolated keys and networks, limits {limits//1024**2} MiB")
    return sorted(services)


def sample(service):
    # cgroup v2 includes file cache. Peaks need not be simultaneous.
    values = output("exec", container(service), "cat",
                    "/sys/fs/cgroup/memory.current", "/sys/fs/cgroup/memory.peak", "/sys/fs/cgroup/memory.max")
    current, peak, limit = map(int, values.split())
    assert 0 < current <= limit and 0 < peak <= limit
    return current, peak


def memory(services):
    with ThreadPoolExecutor(max_workers=6) as workers:
        values = list(workers.map(sample, services))
    current, peaks = [sum(column)/1024**2 for column in zip(*values)]
    for name, (value, peak) in zip(services, values):
        print(f"MEM {name} current={value/1024**2:.2f} peak={peak/1024**2:.2f} MiB")
    # Pause containers have no shell. Include their actual usage separately from application peaks.
    ids = [infra(service) for service in services]
    stats = output("stats", "--no-stream", "--format", "{{json .}}", *ids)
    samples = [json.loads(line) for line in stats.splitlines()]
    assert {row["ContainerID"] for row in samples} == set(ids)
    overhead = sum(row["MemUsage"] for row in samples) / 1024**2
    print(f"TOTAL {len(values)} pods app={current:.2f} infra={overhead:.2f} current={current+overhead:.2f}"
          f" sum-of-app-peaks={peaks:.2f} MiB")
    if peaks + overhead >= 3072:
        raise RuntimeError("Insufficient headroom for the 4 GiB demo budget")


if __name__ == "__main__":
    memory(topology())
