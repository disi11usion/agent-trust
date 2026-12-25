"""Loopback protocol tests with per-suite temporary identities."""
from base64 import b64encode, b64decode
from contextlib import ExitStack, contextmanager
from functools import lru_cache
from hashlib import sha256
from http.cookiejar import CookieJar
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import time
from urllib.error import HTTPError, URLError
from urllib.request import build_opener, HTTPCookieProcessor, Request, ProxyHandler
from uuid import uuid4

backend = Path(__file__).resolve().parents[2] / "backend"
PURCHASE = "比较三家商户，购买最低价的同款机械键盘，预算500元"
OPEN = "比较三家商户，同款机械键盘，合理就行"
QUERY = "比较三家商户，仅查询同款机械键盘价格"


def ports():
    # Avoid collisions with outgoing ephemeral HTTP sockets during parallel acceptance.
    for _ in range(100):
        base = 21000 + 20 * secrets.randbelow(450)
        with ExitStack() as sockets:
            try:
                for port in range(base, base + 21):
                    sockets.enter_context(socket.socket()).bind(("127.0.0.1", port))
                return base
            except OSError:
                continue
    raise RuntimeError("No available test port block")


def client():
    return build_opener(ProxyHandler({}), HTTPCookieProcessor(CookieJar()))


def exchange(port, path, body=None, browser=None, expected=200):
    if body is not None and not isinstance(body, bytes):
        body = json.dumps(body, ensure_ascii=False).encode()
    req = Request(f"http://127.0.0.1:{port}{path}", data=body, headers={"Content-Type": "application/json", "Origin": f"http://127.0.0.1:{port}"})
    try:
        response = (browser or client()).open(req, timeout=15)
    except HTTPError as error:
        response = error
    with response:
        raw = response.read()
        assert response.status == expected, (path, response.status, raw[:180])
        return raw


def ready(proc, port, path):
    for _ in range(250):
        if proc.poll() is not None:
            raise RuntimeError(f"Process {proc.pid} failed. Check backend/target/manifest.log")
        try:
            raw = exchange(port, path)
            if path=="/actuator/health":
                assert json.loads(raw)["status"]=="UP"
            return
        except (URLError,AssertionError):
            time.sleep(.08)
    raise TimeoutError(path)


def test_psql():
    return ["psql", "-XAtq", "-v", "ON_ERROR_STOP=1", "-h", str(backend.parent / ".local"),
            "-p", os.getenv("AGENT_TRUST_DB_PORT", "55432"), "-U", "agent_trust", "-d", "agent_trust_test"]


@contextmanager
def isolated_schema():
    schema = "isolated_" + uuid4().hex
    subprocess.run(test_psql() + ["-c", f"CREATE SCHEMA {schema}"], check=True)
    try:
        yield schema
    finally:
        subprocess.run(test_psql() + ["-c", f"DROP SCHEMA {schema} CASCADE"], check=True)


def read_sql(schema, statement):
    assert schema.startswith("isolated_") and schema[9:].isalnum()
    sql = 'BEGIN READ ONLY; SET search_path TO :"schema";\n' + statement + ';ROLLBACK;'
    return subprocess.check_output(test_psql() + ["-v", "schema=" + schema], input=sql, text=True).strip()


def sign(folder, value, kind):
    raw = json.dumps(value, ensure_ascii=False).encode()
    with tempfile.NamedTemporaryFile() as data:
        data.write(f"AgentTrust/{kind}/v1\n".encode() + raw)
        data.flush()
        signature = subprocess.check_output(["openssl", "pkeyutl", "-sign", "-rawin", "-inkey",
                                             folder / "platform.pk8", "-in", data.name])
    return json.dumps(dict(payload=b64encode(raw).decode(), signature=b64encode(signature).decode(),
                           keyId=digest((folder / "platform.pub").read_bytes()))).encode()


def stop(process):
    if process.poll() is None:
        process.terminate()
        process.wait(5)


def digest(raw):
    return sha256(raw).hexdigest()


@lru_cache(maxsize=256)
def verified(folder, kind, raw):
    envelope = json.loads(raw)
    public = folder / "platform.pub"
    assert digest(public.read_bytes()) == envelope["keyId"]
    payload = b64decode(envelope["payload"], validate=True)
    with tempfile.NamedTemporaryFile() as data, tempfile.NamedTemporaryFile() as signature:
        data.write(f"AgentTrust/{kind}/v1\n".encode() + payload)
        signature.write(b64decode(envelope["signature"], validate=True))
        data.flush()
        signature.flush()
        subprocess.run(["openssl", "pkeyutl", "-verify", "-rawin", "-pubin", "-inkey", public,
                        "-in", data.name, "-sigfile", signature.name], stdout=subprocess.DEVNULL, check=True)
    return json.loads(payload)


def handoff(stack, browser):
    """Exercise the HTML form without exposing its bearer in diagnostics or URLs."""
    from urllib.parse import urlencode
    from urllib.request import HTTPRedirectHandler
    import re

    class NoRedirect(HTTPRedirectHandler):
        def redirect_request(self, *args, **kwargs):
            return None

    page = exchange(stack.api, "/api/handoff", browser=browser)
    values = re.findall(rb'name="subject" value="([a-f0-9]{64})"', page)
    assert len(values) == 1
    jar, = [h.cookiejar for h in browser.handlers if isinstance(h, HTTPCookieProcessor)]
    req = Request(f"http://127.0.0.1:{stack.base+18}/trace-api/session",
                  data=urlencode({"subject": values[0]}).encode(),
                  headers={"Origin": stack.apps["Business"].env["APP_ORIGIN"]})
    try:
        build_opener(ProxyHandler({}), HTTPCookieProcessor(jar), NoRedirect()).open(req, timeout=5)
    except HTTPError as error:
        with error:
            assert error.code == 303 and error.headers["Location"] == "/"
            return
    raise AssertionError("Expected a redirect")
