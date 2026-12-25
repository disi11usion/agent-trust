"""Record only owned processes. Refuse to signal a PID reused by another process."""
from http.client import HTTPConnection, HTTPException
import json
import os
import signal
import socket
import subprocess
import time


def database(stack, action):
    env = dict(os.environ, AGENT_TRUST_TEST_ONLY="1" if stack.test else "0")
    subprocess.run(["./scripts/local-db.sh", action], cwd=stack.root, env=env, check=True)


def database_id(stack):
    # The PID and postmaster startup epoch identify a particular cluster invocation.
    try:
        lines = (stack.root / ".local/pgdata/postmaster.pid").read_text().splitlines()
        return [lines[0], lines[2]]
    except (FileNotFoundError, IndexError):
        return None


def identity(pid):
    if not isinstance(pid, int) or pid < 2:
        return None
    result = subprocess.run(["ps", "-ww", "-p", str(pid), "-o", "stat=", "-o", "lstart=", "-o", "comm="],
                            env=dict(os.environ, LC_ALL="C"), text=True, capture_output=True)
    if result.returncode == 1 and not result.stderr:
        return None
    result.check_returncode()
    fields = result.stdout.strip().split(None, 1)
    return fields[1] if len(fields) == 2 and not fields[0].startswith("Z") else None


def healthy(service):
    conn = HTTPConnection("127.0.0.1", service["port"], timeout=1)
    try:
        conn.request("GET", service["health"])
        res = conn.getresponse()
        return res.status == 200 and (service["name"] != "Platform" or json.load(res)["status"] == "UP")
    except (OSError, HTTPException, ValueError, KeyError):
        return False
    finally:
        conn.close()


def check_ports(stack, apps):
    ports = [a.port for a in apps] + [stack.base + 9]
    if len(set(ports)) != len(ports):
        raise ValueError("服务端口冲突")
    for port in ports:
        with socket.socket() as sock:
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            try:
                sock.bind(("127.0.0.1", port))
            except OSError as error:
                raise RuntimeError(f"无法使用 127.0.0.1:{port}") from error


def save(stack, state):
    pending = stack.state / "pending.json"
    pending.write_text(json.dumps(state))
    pending.replace(stack.state / "processes.json")


def start(stack, apps):
    state = {"services": [], "db": None}
    children = []
    previous = database_id(stack)
    try:
        try:
            database(stack, "start")
        finally:
            if not previous:
                state["db"] = database_id(stack)
            save(stack, state)
        for app in apps:
            path = stack.state / (app.name + ".log")
            with path.open("ab") as log:
                proc = subprocess.Popen(app.command, env=app.env, cwd=app.cwd, start_new_session=True,
                                        stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT)
            children.append(proc)
            service = dict(name=app.name, pid=proc.pid, port=app.port, health=app.health, id=identity(proc.pid))
            state["services"].append(service)
            save(stack, state)
            deadline = time.monotonic() + 60
            while True:
                if proc.poll() is not None or not service["id"] or time.monotonic() > deadline:
                    raise RuntimeError(f"{app.name} 未就绪，查看 {path}")
                if healthy(service):
                    break
                time.sleep(.1)
            print(f"{app.name} 已就绪 http://127.0.0.1:{app.port}", flush=True)
    except BaseException:
        for proc in reversed(children):
            if proc.poll() is None:
                proc.terminate()
        for proc in children:
            proc.wait(timeout=30)
        finish(stack, state)
        raise


def finish(stack, state):
    if state["db"] and database_id(stack) == state["db"]:
        database(stack, "stop")
    (stack.state / "processes.json").unlink(missing_ok=True)


def alive(service):
    return service["id"] and identity(service["pid"]) == service["id"]


def stop(stack, state):
    pending = []
    for service in reversed(state["services"]):
        if alive(service):
            try:
                os.kill(service["pid"], signal.SIGTERM)
                pending.append(service)
            except ProcessLookupError:
                pass
    deadline = time.monotonic() + 30
    while pending:
        pending = [s for s in pending if alive(s)]
        if pending and time.monotonic() > deadline:
            raise RuntimeError("未停止 " + ", ".join(s["name"] for s in pending))
        time.sleep(.1)
    finish(stack, state)


def status(state):
    running = True
    for service in state["services"]:
        ok = alive(service) and healthy(service)
        running &= bool(ok)
        print(service["name"], service["pid"], service["port"], "就绪" if ok else "异常")
    return running and bool(state["services"])
