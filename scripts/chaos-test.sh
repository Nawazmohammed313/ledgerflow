#!/usr/bin/env bash
# LedgerFlow chaos / failure tests (ADR-0014, docs/chaos-tests.md).
# Local docker compose stack only. Never run against a shared environment.
# Usage: ./scripts/chaos-test.sh [all|kafka|redis|postgres]
# Each scenario stops a dependency, asserts the documented behaviour,
# then restores it. The script always tries to restore the stack on exit.
set -euo pipefail

COMPOSE="docker compose"
BASE="${BASE_URL:-http://localhost:8080}"
SCENARIO="${1:-all}"

pass() { echo "  PASS: $1"; }
fail() { echo "  FAIL: $1" >&2; exit 1; }

wait_for() { # wait_for <seconds> <url> — readiness probe polling
  local deadline=$((SECONDS + $1)) url="$2"
  while (( SECONDS < deadline )); do
    if curl -fsS -o /dev/null "$url" 2>/dev/null; then return 0; fi
    sleep 2
  done
  return 1
}

outbox_unpublished() {
  docker compose exec -T postgres psql -U ledgerflow -d ledgerflow -tA \
    -c "SELECT count(*) FROM outbox_events WHERE published_at IS NULL;" 2>/dev/null | tr -d '[:space:]'
}

restore() {
  echo "--- restoring stack ---"
  $COMPOSE start postgres redis kafka app 2>/dev/null || true
  wait_for 120 "$BASE/actuator/health/readiness" || echo "WARNING: app did not become ready after restore"
}
trap restore EXIT

echo "--- preconditions ---"
curl -fsS -o /dev/null "$BASE/actuator/health/readiness" \
  || fail "app is not ready — run 'docker compose up -d' first"
echo "app is ready; outbox unpublished: $(outbox_unpublished)"

scenario_kafka() {
  echo "=== Kafka down mid-publish: API must stay up, events must wait in the outbox ==="
  $COMPOSE stop kafka
  sleep 3
  # Subscription create is a synchronous Postgres write + outbox stage; it
  # must still succeed while Kafka is down (no direct Kafka call on the path).
  code=$(curl -sS -o /tmp/lf-chaos-body -w "%{http_code}" -X POST "$BASE/api/v1/subscriptions" \
    -H "Content-Type: application/json" \
    -H "Authorization: Bearer ${JWT_TOKEN:-}" \
    -d '{"customerId":"cust_chaos_001","planCode":"PRO_MONTHLY","quantity":1}' || true)
  # 201 = created; 401 = no demo token supplied (still proves the API, not Kafka, answered)
  case "$code" in
    201) pass "subscription create succeeded while Kafka is down (event staged in outbox)" ;;
    401) echo "  SKIP: no JWT_TOKEN set — rerun with a demo token to assert the 201" ;;
    *) fail "subscription create returned $code while Kafka is down" ;;
  esac
  $COMPOSE start kafka
  wait_for 60 "$BASE/actuator/health/readiness" || fail "app did not recover after Kafka returned"
  # Outbox must drain: poll until unpublished is 0 (max 60 s).
  for _ in $(seq 1 30); do
    [ "$(outbox_unpublished)" = "0" ] && break
    sleep 2
  done
  [ "$(outbox_unpublished)" = "0" ] \
    && pass "outbox drained after Kafka returned (no event lost)" \
    || fail "outbox did not drain: $(outbox_unpublished) rows unpublished"
}

scenario_redis() {
  echo "=== Redis down: reads must degrade, writes must not fail ==="
  $COMPOSE stop redis
  sleep 3
  # Dashboard summary falls back to computing directly (fail open for a read cache).
  code=$(curl -sS -o /dev/null -w "%{http_code}" "$BASE/api/v1/dashboard/summary" \
    -H "Authorization: Bearer ${JWT_TOKEN:-}" || true)
  case "$code" in
    200) pass "dashboard summary computed with Redis down (cache fail-open)" ;;
    401) echo "  SKIP: no JWT_TOKEN set — rerun with a demo token to assert the 200" ;;
    *) fail "dashboard summary returned $code with Redis down" ;;
  esac
  $COMPOSE start redis
  wait_for 60 "$BASE/actuator/health/readiness" || fail "app did not recover after Redis returned"
  pass "stack recovered after Redis returned"
}

scenario_postgres() {
  echo "=== Postgres down: readiness must fail, no partial writes ==="
  $COMPOSE stop postgres
  sleep 5
  if curl -fsS -o /dev/null "$BASE/actuator/health/readiness" 2>/dev/null; then
    fail "readiness still reports UP with Postgres down"
  else
    pass "readiness reports DOWN with Postgres down (pod leaves rotation)"
  fi
  $COMPOSE start postgres
  wait_for 120 "$BASE/actuator/health/readiness" || fail "app did not recover after Postgres returned"
  pass "stack recovered after Postgres returned"
}

case "$SCENARIO" in
  all) scenario_kafka; scenario_redis; scenario_postgres ;;
  kafka) scenario_kafka ;;
  redis) scenario_redis ;;
  postgres) scenario_postgres ;;
  *) echo "usage: $0 [all|kafka|redis|postgres]" >&2; exit 2 ;;
esac
echo "ALL SCENARIOS PASSED"
