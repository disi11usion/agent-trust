"""Run the historical EVID-57 UI suite (e59ae39) with real local services, a disposable schema and isolated child PIDs."""
import os
import signal
from pathlib import Path
import subprocess
import time
from urllib.error import URLError

from external_fixture import backend, exchange, fixture, stop

with fixture(legacy57=True) as stack:
    ui = stack.base+12
    env = dict(os.environ, E57_API_PORT=str(stack.api), E57_RUN_PORT=str(stack.runner), E57_UI_PORT=str(ui),
               E57_ORCHESTRATOR_PID=str(stack.peers["Orchestrator"].pid),
               E57_PLANNER_PID=str(stack.peers["PlannerAgent"].pid))
    app = Path(os.environ.get("E57_UI_COPY", backend.parent/"frontend")).resolve()
    server = subprocess.Popen([str(app/"node_modules/.bin/vite"),"--port",str(ui),"--strictPort"], cwd=app, env=env)
    try:
        for _ in range(150):
            try:
                exchange(ui, "/")
                break
            except URLError:
                time.sleep(.1)
        else:
            raise TimeoutError("Vite")
        subprocess.run(["bun","run","test:external"], cwd=app, env=env, check=True, timeout=240)
        stack.no_effects()
    finally:
        stack.peers["PlannerAgent"].send_signal(signal.SIGCONT)
        stop(server)
