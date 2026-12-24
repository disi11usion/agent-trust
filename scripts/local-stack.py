#!/usr/bin/env python3
"""One-command local development stack. No container or remote deployment."""
import argparse
import fcntl
import json
import os
from pathlib import Path
import subprocess
import sys

from local_stack import Stack, prepare_keys, processes
from local_stack_control import check_ports, start, status, stop


def build(stack, ui):
    subprocess.run(["cargo", "build", "--release", "--locked"], cwd=stack.root / "mock-agents", check=True)
    subprocess.run(["./mvnw", "-DskipTests", "package"], cwd=stack.root / "backend", check=True)
    subprocess.run(["bun", "install", "--frozen-lockfile"], cwd=stack.root / "apps", check=True)
    if ui:
        subprocess.run(["bun", "install", "--frozen-lockfile"], cwd=stack.root / "frontend", check=True)


def main():
    cli = argparse.ArgumentParser(
        description="管理本机 PostgreSQL、Java 平台、13 个独立 Rust 进程及 Vite。",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog="""默认使用项目开发库 agent_trust 与 .local/stack，保留 .local/evidence-keys。
三条命令均设置 AGENT_TRUST_TEST_ONLY=1 可使用已有测试库 agent_trust_test，
独立 schema local_stack 和 .local/stack-test。stop 保留数据、密钥和原已运行的数据库。
AGENT_TRUST_HTTP_PORT 默认 8080，AGENT_TRUST_UI_PORT 默认 5173，
AGENT_TRUST_BASE_PORT 默认 19093，编排端口 +8，证据端口 +9，最大偏移 +16。
仅限本机开发。首次启动需要 PostgreSQL 19、OpenSSL、JDK 25、Rust、Bun 和 Node.js。""")
    cli.add_argument("action", choices=("start", "status", "stop"), help="启动、检查或停止")
    cli.add_argument("--no-build", action="store_true", help="启动时使用已有的发布二进制、JAR 和前端依赖")
    cli.add_argument("--no-ui", action="store_true", help="启动时跳过 Vite 和前端依赖安装")
    args = cli.parse_args()
    mode = os.getenv("AGENT_TRUST_TEST_ONLY", "0")
    if mode not in ("0", "1"):
        cli.error("AGENT_TRUST_TEST_ONLY 只能为 0 或 1")
    stack = Stack(Path(__file__).resolve().parents[1], test=mode == "1")
    stack.state.mkdir(parents=True, exist_ok=True)
    manifest = stack.state / "processes.json"
    with (stack.state / "lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        if args.action == "start":
            if manifest.exists():
                raise RuntimeError("已有启动记录，请先执行 status 或 stop")
            apps = list(processes(stack, not args.no_ui))
            check_ports(stack, apps)
            if not args.no_build:
                build(stack, not args.no_ui)
            prepare_keys(stack)
            start(stack, apps)
            print("日志与台账目录", stack.state)
        elif not manifest.exists():
            print("未启动", stack.state)
            return int(args.action == "status")
        elif args.action == "status":
            return int(not status(json.loads(manifest.read_text())))
        else:
            stop(stack, json.loads(manifest.read_text()))
            print("已停止", stack.state)
    return 0


if __name__ == "__main__":
    os.umask(0o077)
    try:
        sys.exit(main())
    except (OSError, RuntimeError, ValueError, subprocess.SubprocessError) as error:
        sys.exit(str(error))
