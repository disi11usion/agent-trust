#!/bin/sh
# Daily checks share the CI builds. Full runs use the same integration suite as CI.
set -eu
cd "$(dirname "$0")/.."
if [ "$#" -gt 1 ]; then
  echo 'Usage: scripts/check.sh [quick|full|backend|frontend|rust|deploy]' >&2
  exit 2
fi

# Only the backend group owns the test DB and backend/target.
finish_checks() {
  status=0
  ./scripts/check.sh "$1" || status=$?
  wait "$2" || status=$?
  exit "$status"
}

suite=${1:-quick}
case "$suite" in
  quick)
    echo 'Demo: purchase, price drift and meeting. Run ./scripts/check.sh full before committing.'
    (cd apps && bun install --frozen-lockfile)
    (cd apps && bun run check && bun run test) &
    finish_checks smoke "$!"
    ;;
  full|all)
    (
      ./scripts/check.sh rust
      ./scripts/check.sh frontend
      ./scripts/check.sh deploy
    ) &
    finish_checks backend "$!"
    ;;
  backend|smoke)
    if [ "${GITHUB_ACTIONS:-}" != true ]; then
      AGENT_TRUST_TEST_ONLY=1 ./scripts/local-db.sh start
    fi
    echo 'Core verification on agent_trust_test'
    (cd backend && ./mvnw --batch-mode --no-transfer-progress verify)
    (cd mock-agents && cargo build --release --locked)
    python3 -B -m scripts.local.local_stack_test
    if [ "$suite" = smoke ]; then
      exec python3 -B scripts/settlement-scenarios.py smoke
    fi
    python3 -B -m scripts.integration.manifest_test
    python3 -B -m scripts.integration.reconciliation
    python3 -B -m scripts.integration.contract_switch
    python3 -B -m scripts.integration.key_retirement
    python3 -B -m scripts.integration.client_messages
    python3 -B -m scripts.integration.isolated_apps
    python3 -B -m scripts.integration.unknown_task
    python3 -B -m scripts.integration.transfer_integrity
    (cd mock-agents && cargo build --release --locked --example evidence_peer)
    python3 -B -m scripts.experiments.evidence
    python3 -B scripts/settlement-scenarios.py demo
    ;;
  frontend)
    cd apps
    bun install --frozen-lockfile
    bun run check
    bun run prettier --check playwright.config.ts business/src shared/src trace/src business/*.ts shared/*.ts trace/*.ts e2e external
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
