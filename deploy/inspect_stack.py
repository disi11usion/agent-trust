"""Check the actual containers without printing their environment or secrets."""
from concurrent.futures import ThreadPoolExecutor
import json
from pathlib import Path
from local import PROJECT, guard, output
from rehearse import compose

ROLES = ("SearchAgent-A", "SearchAgent-B", "SearchAgent-C", "ComparisonAgent", "PlannerAgent",
         "OrderAgent", "PaymentAgent", "SchedulerAgent", "BookingAgent", "CalendarAgent", "Merchant")
FIELDS = ('{{.Config.User}} {{.HostConfig.ReadonlyRootfs}} {{.HostConfig.Memory}} '
          '{{.State.Health.Status}} {{json .HostConfig.PortBindings}}')


def topology():
    guard()
    names = {r.lower(): r for r in ROLES}
    services = set(compose("config", "--services").split())
    assert services == {*names, "postgres", "edge", "api"}
    members, limits = {}, 0
    for name in sorted(services):
        container = compose("ps", "-q", name)
        user, readonly, limit, status, ports = output("docker", "inspect", "-f", FIELDS, container).split(" ", 4)
        assert int(user.split(":")[0]) > 0 and readonly == "true" and int(limit) > 0 and status == "healthy", name
        limits += int(limit)
        bindings = json.loads(ports)
        if name != "edge":
            assert not bindings, name
        else:
            assert set(bindings) == {"80/tcp", "443/tcp"}
            assert all(v[0]["HostIp"] == "127.0.0.1" for v in bindings.values())
        mounted = json.loads(output("docker", "inspect", "-f", "{{json .Mounts}}", container))
        if name in names:
            files = {m["Destination"]: m for m in mounted}
            role = names[name]
            expected = {"/app/agent", "/keys/platform.pub", "/secrets/own.pk8"}
            if name == "merchant":
                expected = {"/app/merchant", "/keys/platform.pub", "/secrets/own.pk8", "/secrets/reader", "/journal"}
            assert set(files) == expected, name
            assert Path(files["/secrets/own.pk8"]["Source"]).name == role + ".pk8"
            assert all(m["RW"] == (path == "/journal") for path, m in files.items())
        networks = json.loads(output("docker", "inspect", "-f", "{{json .NetworkSettings.Networks}}", container))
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
    for name in members:
        if name != "edge":
            assert output("docker", "network", "inspect", "-f", "{{.Internal}}", PROJECT+"_"+name) == "true"
    assert limits <= 3072 * 1024**2
    print(f"PASS {len(services)} healthy non-root read-only containers, isolated keys and networks, limits {limits//1024**2} MiB")
    return sorted(services)


def sample(service):
    # cgroup v2 includes file cache. Peaks need not be simultaneous.
    values = output("docker", "exec", compose("ps", "-q", service), "cat",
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
    print(f"TOTAL {len(values)} containers current={current:.2f} sum-of-peaks={peaks:.2f} MiB")
    if peaks >= 3072:
        raise RuntimeError("Insufficient headroom for the 4 GiB demo budget")


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Run without Python optimization")
    memory(topology())
