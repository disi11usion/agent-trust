#!/bin/sh
# Daily checks share the CI builds. Full runs use the same integration suite as CI.
set -eu
cd "$(dirname "$0")/.."
if [ "$#" -gt 1 ]; then
  echo 'Usage: scripts/check.sh [quick|full|backend|frontend|rust|deploy]' >&2
  exit 2
fi

suite=${1:-quick}
case "$suite" in
  quick|full|all)
    backend=backend
    if [ "$suite" = quick ]; then
      backend=smoke
      echo 'Quick: purchase, drift, calendar and 32 concurrent payments. Run ./scripts/check.sh full for CI coverage.'
    fi
    # Only the backend group owns the test DB and backend/target.
    (
      ./scripts/check.sh rust
      ./scripts/check.sh frontend
      ./scripts/check.sh deploy
    ) &
    checks=$!
    status=0
    ./scripts/check.sh "$backend" || status=$?
    wait "$checks" || status=$?
    exit "$status"
    ;;
  backend|smoke)
    if [ "${GITHUB_ACTIONS:-}" != true ]; then
      AGENT_TRUST_TEST_ONLY=1 ./scripts/local-db.sh start
    fi
    echo 'Core verification on agent_trust_test'
    (cd backend && ./mvnw --batch-mode --no-transfer-progress verify)
    (cd mock-agents && cargo build --release --locked)
    python3 -B scripts/local_stack_test.py
    if [ "$suite" = smoke ]; then
      exec python3 -B scripts/settlement-scenarios.py smoke
    fi
    python3 -B scripts/manifest_test.py
    python3 -B scripts/client_messages.py
    python3 -B scripts/boundaries.py
    python3 -B scripts/isolated_apps.py
    python3 -B scripts/scenarios60.py
    python3 -B scripts/unknown_task.py
    python3 -B scripts/settlement-scenarios.py core
    ;;
  frontend)
    cd apps
    bun install --frozen-lockfile
    bun run check
    bun run prettier --check business/src shared/src trace/src business/*.ts shared/*.ts trace/*.ts e2e external
    bun run build
    bun run test
    ;;
  rust)
    cd mock-agents
    cargo fmt --check
    cargo clippy --locked --all-targets -- -D warnings
    cargo test --locked
    ;;
  deploy)
    PYTHONPATH=deploy:deploy/pull python3 -B -m unittest discover -s deploy/tests -v
    ;;
  *)
    echo 'Usage: scripts/check.sh [quick|full|backend|frontend|rust|deploy]' >&2
    exit 2
    ;;
esac
