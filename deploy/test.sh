#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
TEST_ADMIN=$(openssl rand -hex 32)
TEST_OWNER=$(openssl rand -hex 32)
TEST_API=$(openssl rand -hex 32)
export TEST_ADMIN TEST_OWNER TEST_API
project="hw-test-$(openssl rand -hex 6)"
stack() {
  docker compose --env-file /dev/null -p "$project" -f docker-compose.test.yml "$@"
}
trap 'stack down --volumes --rmi local' EXIT
stack up --build --exit-code-from test --abort-on-container-exit
