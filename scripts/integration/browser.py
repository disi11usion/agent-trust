"""Run Chrome against disposable identities and a real test schema, leaving local-stack untouched."""
from contextlib import ExitStack
import os
import subprocess
import sys

from scripts.integration.manifest_test import running
from scripts.integration.wire60 import ready, stop
from scripts.local.local_stack import processes


def configure_ui(stack):
    stack.ui = stack.base + 19


if __name__ == "__main__":
    with running(setup=configure_ui) as stack, ExitStack() as resources:
        for app in processes(stack, True):
            if app.name.startswith("Vite-"):
                server = subprocess.Popen(app.command, cwd=app.cwd, env=app.env)
                resources.callback(stop, server)
                ready(server, app.port, app.health)
        subprocess.run(["bun", "run", "test:e2e", *sys.argv[1:]], cwd=stack.root / "apps",
                       env=dict(os.environ, STACK_UI_PORT=str(stack.ui)), check=True)
