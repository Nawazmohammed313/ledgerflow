#!/usr/bin/env bash
# LedgerFlow demo requests. Requires the app on http://localhost:8080.
# Signs in first as the demo owner (local demo issuer) and uses the
# access token for every call. Unauthenticated calls are 401.
# Demo password default: Demo-Owner-2026! (local demo only — override
# with DEMO_PASSWORD_DEMO_OWNER; see SECURITY.md).
set -euo pipefail
BASE="${BASE_URL:-http://localhost:8080}"
DEMO_PASSWORD="${DEMO_PASSWORD_DEMO_OWNER:-Demo-Owner-2026!}"

echo "== health =="
curl -s "$BASE/actuator/health"; echo

echo "== sign in as demo-owner (demo issuer) =="
TOKEN=$(curl -s -X POST "$BASE/auth/demo/login" \
  -H 'Content-Type: application/json' \
  -d "{\"username\":\"demo-owner\",\"password\":\"$DEMO_PASSWORD\"}" \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)["accessToken"])')
if [ -z "$TOKEN" ]; then echo "sign-in failed — is the app up and demo login enabled?"; exit 1; fi
echo "signed in (access token is 15 minutes; refresh with /auth/demo/refresh)"

echo "== unauthenticated call (expect 401) =="
curl -s -o /dev/null -w '%{http_code}\n' "$BASE/api/v1/subscriptions"

echo "== create subscription (idempotent) =="
curl -s -X POST "$BASE/api/v1/subscriptions" \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: demo-sub-001' -H 'X-Tenant-Id: demo-tenant' \
  -d '{"customerId":"cust_demo_001","planCode":"PRO_MONTHLY","quantity":2}'; echo

echo "== replay same key (should return stored response, no duplicate) =="
curl -s -X POST "$BASE/api/v1/subscriptions" \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: demo-sub-001' -H 'X-Tenant-Id: demo-tenant' \
  -d '{"customerId":"cust_demo_001","planCode":"PRO_MONTHLY","quantity":2}'; echo

echo "== list subscriptions =="
curl -s "$BASE/api/v1/subscriptions" -H "Authorization: Bearer $TOKEN"; echo

echo "== post balanced ledger entry =="
curl -s -X POST "$BASE/api/v1/ledger/postings" \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: demo-post-001' \
  -d '{"reference":"inv_demo_001","lines":[
        {"account":"ACCOUNTS_RECEIVABLE","debitCents":4999,"creditCents":0},
        {"account":"SUBSCRIPTION_REVENUE","debitCents":0,"creditCents":4999}]}'; echo

echo "== ingest usage =="
curl -s -X POST "$BASE/api/v1/metering/events" \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"eventId":"evt_demo_001","subscriptionId":"sub_demo_001","metric":"api_calls","quantity":1500}'; echo

echo "== run reconciliation =="
curl -s -X POST "$BASE/api/v1/reconciliation/run?date=2026-12-01" -H "Authorization: Bearer $TOKEN"; echo

echo "== dashboard summary =="
curl -s "$BASE/api/v1/dashboard/summary" -H "Authorization: Bearer $TOKEN"; echo

echo "== wrong-role call (demo-reader cannot create — expect 403) =="
READER_TOKEN=$(curl -s -X POST "$BASE/auth/demo/login" \
  -H 'Content-Type: application/json' \
  -d "{\"username\":\"demo-reader\",\"password\":\"${DEMO_PASSWORD_DEMO_READER:-Demo-Reader-2026!}\"}" \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)["accessToken"])')
curl -s -o /dev/null -w '%{http_code}\n' -X POST "$BASE/api/v1/subscriptions" \
  -H "Authorization: Bearer $READER_TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"customerId":"cust_demo_002","planCode":"PRO_MONTHLY","quantity":1}'
