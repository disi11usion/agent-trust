#!/bin/sh
# Keep local checks and pull requests on the same commands.
set -eu
cd "$(dirname "$0")/.."
if [ "$#" -gt 1 ]; then
  echo 'Usage: scripts/check.sh [backend|frontend|rust|deploy]' >&2
  exit 2
fi

case "${1:-all}" in
  all)
    # Only the backend group owns the test DB and backend/target.
    (
      ./scripts/check.sh rust
      ./scripts/check.sh frontend
      ./scripts/check.sh deploy
    ) &
    checks=$!
    status=0
    ./scripts/check.sh backend || status=$?
    wait "$checks" || status=$?
    exit "$status"
    ;;
  backend)
    if [ "${GITHUB_ACTIONS:-}" != true ]; then
      AGENT_TRUST_TEST_ONLY=1 ./scripts/local-db.sh start
    fi
    echo 'Core verification on agent_trust_test (use ./mvnw -Pfull verify for stress tests)'
    (cd backend && ./mvnw --batch-mode --no-transfer-progress verify)
    (cd mock-agents && cargo build --release --locked)
    python3 -B scripts/local_stack_test.py
    python3 -B scripts/manifest_test.py
    python3 -B scripts/scenarios60.py
    python3 -B scripts/unknown_task.py
    python3 -B scripts/settlement-scenarios.py core
    ;;
  frontend)
    cd frontend
    bun install --frozen-lockfile
    bun run prettier --check src e2e external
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
    echo 'Usage: scripts/check.sh [backend|frontend|rust|deploy]' >&2
    exit 2
    ;;
esac
