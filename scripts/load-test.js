// LedgerFlow k6 load test — method, not results. See docs/load-test-results.md.
// Run:  k6 run scripts/load-test.js   (against a local `docker compose up` stack)
// The script records p50/p95/p99 per endpoint. No numbers are claimed here;
// record the output in docs/load-test-results.md after a run.
//
// Scenarios (mixed workload):
//   60% metering ingest (unique eventId per iteration),
//   15% subscription reads (bounded list, limit=20),
//   15% cursor-paginated subscription reads (GET /page, walks one cursor),
//   10% dashboard summary (cached 30 s — the first request per VU warms it).
// Thresholds are targets, not results: p99 < 300 ms, error rate < 1%.
// Auth: the API enforces JWT auth (ADR-0013). Set JWT_TOKEN to a demo
// token (see scripts/demo-curls.sh for how to obtain one) — without it
// the API returns 401, which the checks below report as failures rather
// than silently passing. Health/readiness stay unauthenticated.
import http from "k6/http";
import { check, sleep } from "k6";

export const options = {
  stages: [
    { duration: "1m", target: 20 },   // ramp
    { duration: "5m", target: 50 },   // sustained load
    { duration: "1m", target: 0 },    // ramp down
  ],
  thresholds: {
    http_req_duration: ["p(99)<300"], // target only — see docs/load-test-results.md
    http_req_failed: ["rate<0.01"],
  },
};

const BASE = __ENV.BASE_URL || "http://localhost:8080";
const TOKEN = __ENV.JWT_TOKEN || "";

function authHeaders(extra) {
  const headers = Object.assign({ "Content-Type": "application/json" }, extra || {});
  if (TOKEN) {
    headers["Authorization"] = `Bearer ${TOKEN}`;
  }
  return { headers };
}

export function setup() {
  // Fail fast with a clear message when the stack is not up, instead of
  // recording 7 minutes of connection-refused as "results".
  const health = http.get(`${BASE}/actuator/health/readiness`);
  if (health.status !== 200) {
    throw new Error(`readiness is ${health.status} — is the stack up? (docker compose up -d)`);
  }
  if (!TOKEN) {
    console.warn("JWT_TOKEN is not set: authenticated endpoints will 401. See scripts/demo-curls.sh.");
  }
}

export default function () {
  // 60% metering ingest, 15% subscription reads, 15% cursor pages, 10% dashboard summary.
  const roll = Math.random();
  let res;
  if (roll < 0.6) {
    const eventId = `evt_load_${__VU}_${__ITER}`;
    res = http.post(
      `${BASE}/api/v1/metering/events`,
      JSON.stringify({ eventId, subscriptionId: "sub_demo_001", metric: "api_calls", quantity: 10 }),
      authHeaders()
    );
    check(res, { "ingest 201 or duplicate 200": (r) => r.status === 201 || r.status === 200 });
  } else if (roll < 0.75) {
    res = http.get(`${BASE}/api/v1/subscriptions?limit=20`, authHeaders());
    check(res, { "subscriptions 200": (r) => r.status === 200 });
  } else if (roll < 0.9) {
    // Cursor page: first page, then follow nextCursor once when present.
    // This exercises the keyset path (no offset scan) under load.
    const first = http.get(`${BASE}/api/v1/subscriptions/page?limit=20`, authHeaders());
    check(first, { "subscriptions page 200": (r) => r.status === 200 });
    if (first.status === 200) {
      const next = first.json("nextCursor");
      if (next) {
        res = http.get(`${BASE}/api/v1/subscriptions/page?limit=20&cursor=${encodeURIComponent(next)}`, authHeaders());
        check(res, { "subscriptions page 2 200": (r) => r.status === 200 });
      }
    }
  } else {
    res = http.get(`${BASE}/api/v1/dashboard/summary`, authHeaders());
    check(res, { "dashboard 200": (r) => r.status === 200 });
  }
  sleep(0.5);
}
