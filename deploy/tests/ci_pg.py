#!/usr/bin/env python3
"""Use the disposable CI container's PostgreSQL 19 clients, without mounting the workspace."""
from pathlib import Path
import subprocess
import sys

tool = Path(sys.argv[0]).name
args = sys.argv[1:]
if tool not in ("psql", "pg_dump", "pg_restore"):
    raise SystemExit("Install as a CI database client")
for flag, value in [("-d", "agent_trust_test"), ("-U", "agent_trust"), ("-p", "55432"),
                    ("-h", str(Path("../.local").resolve()))]:
    if args.count(flag) != 1 or args[args.index(flag)+1] != value:
        raise SystemExit("Expected the isolated test database")
for flag in ("-h", "-p"):
    start = args.index(flag)
    del args[start:start+2]
client = ["docker", "exec", "-i", "agent-trust-ci", tool]
if tool == "pg_dump":
    if args[-2] != "-f":
        raise SystemExit("Expected a local dump destination")
    with Path(args[-1]).open("xb") as stream:
        subprocess.run(client + args[:-2], stdout=stream, check=True)
elif tool == "pg_restore":
    with Path(args[-1]).open("rb") as stream:
        subprocess.run(client + args[:-1], stdin=stream, check=True)
else:
    subprocess.run(client + args, check=True)
