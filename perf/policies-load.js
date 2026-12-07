// k6 load test for the Policy Overview BFF (phase 7, D25).
//
// Target: p95 < 300 ms with 50 concurrent sessions on ~100k rows. Start the stack with the perf data:
//   docker compose down -v
//   LIQUIBASE_CONTEXTS=seed,perf docker compose up --build -d
// Then run (native k6, or the grafana/k6 image; see docs/PERFORMANCE.md):
//   k6 run perf/policies-load.js
//   BASE_URL=http://other-host:8080 k6 run perf/policies-load.js
import http from 'k6/http';
import { check, sleep } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const API = `${BASE_URL}/api/v1/policies`;

export const options = {
  scenarios: {
    dashboard_users: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '10s', target: 50 }, // ramp-up, so JVM warm-up doesn't dominate
        { duration: '60s', target: 50 }, // measured window: 50 concurrent sessions
      ],
      gracefulRampDown: '5s',
    },
  },
  thresholds: {
    http_req_duration: ['p(95)<300'],
    http_req_failed: ['rate<0.01'],
    // Per endpoint, so a fast detail call can't hide a slow list call.
    'http_req_duration{endpoint:list}': ['p(95)<300'],
    'http_req_duration{endpoint:detail}': ['p(95)<300'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

const STATUSES = ['ACTIVE', 'EXPIRED', 'PENDING', 'CANCELLED'];
const LINES = ['PROPERTY', 'CASUALTY', 'A_AND_H', 'MARINE'];
const REGIONS = ['SINGAPORE', 'HONG_KONG', 'AUSTRALIA', 'JAPAN', 'THAILAND', 'MALAYSIA', 'INDONESIA', 'PHILIPPINES'];
const SORTS = ['effectiveDate,desc', 'effectiveDate,asc', 'premiumAmount,desc', 'expiryDate,asc',
  'policyNumber,asc', 'policyholderName,asc', 'status,asc'];
// Names and fragments that exist in the seed and perf data, plus one that matches nothing.
const SEARCH_TERMS = ['tan', 'wei', 'sato', 'priya', 'pte', 'holdings', 'POL-1234', 'zzz'];

/** Runs once: collects real IDs for the detail calls (not part of the measured results). */
export function setup() {
  const ids = [];
  for (let page = 0; page < 5; page++) {
    const res = http.get(`${API}?size=100&page=${page * 37}&sort=policyNumber,asc`, { tags: { endpoint: 'setup' } });
    if (res.status !== 200) {
      throw new Error(`setup: GET ${API} returned ${res.status}. Is the stack up with LIQUIBASE_CONTEXTS=seed,perf?`);
    }
    res.json('content').forEach((p) => ids.push(p.id));
  }
  return { ids };
}

export default function (data) {
  if (Math.random() < 0.6) {
    listPolicies();
  } else {
    getPolicy(pick(data.ids));
  }
  sleep(0.2 + Math.random() * 0.6); // think time between dashboard actions
}

function listPolicies() {
  const params = [`page=${Math.floor(Math.random() * 20)}`, `size=${pick([20, 20, 50, 100])}`, `sort=${pick(SORTS)}`];
  if (Math.random() < 0.5) params.push(...some(STATUSES).map((s) => `status=${s}`));
  if (Math.random() < 0.3) params.push(...some(LINES).map((l) => `lineOfBusiness=${l}`));
  if (Math.random() < 0.4) params.push(...some(REGIONS).map((r) => `region=${r}`));
  if (Math.random() < 0.2) params.push(`q=${encodeURIComponent(pick(SEARCH_TERMS))}`);
  if (Math.random() < 0.1) params.push('flagged=true');
  if (Math.random() < 0.1) params.push(`expiringWithinDays=${pick([7, 30, 90])}`);

  const res = http.get(`${API}?${params.join('&')}`, { tags: { endpoint: 'list', name: 'GET /policies' } });
  check(res, {
    'list: 200': (r) => r.status === 200,
    'list: has content array': (r) => Array.isArray(r.json('content')),
  });
}

function getPolicy(id) {
  const res = http.get(`${API}/${id}`, { tags: { endpoint: 'detail', name: 'GET /policies/{id}' } });
  check(res, {
    'detail: 200': (r) => r.status === 200,
    'detail: right policy': (r) => r.json('id') === id,
  });
}

function pick(values) {
  return values[Math.floor(Math.random() * values.length)];
}

/** One to three distinct values, for multi-value filters (D18). */
function some(values) {
  const shuffled = [...values].sort(() => Math.random() - 0.5);
  return shuffled.slice(0, 1 + Math.floor(Math.random() * 3));
}
