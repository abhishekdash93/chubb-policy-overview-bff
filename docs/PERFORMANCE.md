# Performance

## Target

List and detail endpoints: **p95 < 300 ms with 50 concurrent sessions** (from the brief).

> Last run: **2026-12-07**, against the full stack (summary cache on, Kafka publisher and consumer running), built from commit `fc64aa2`. **Result: all thresholds pass.**

## How to run

The test needs the `perf` dataset (~100k rows, D25), which is only loaded into a **fresh** database volume:

```bash
docker compose down -v                                   # drops the local DB volume (demo data only)
LIQUIBASE_CONTEXTS=seed,perf docker compose up --build -d
# wait until `docker compose ps` shows the app as (healthy); the first start loads the 100k rows
```

Then run k6, either installed natively:

```bash
k6 run perf/policies-load.js
```

or from the official image, with nothing to install (works on Docker Desktop and Linux):

```bash
docker run --rm -i --add-host=host.docker.internal:host-gateway \
  -e BASE_URL=http://host.docker.internal:8080 grafana/k6 run - < perf/policies-load.js
```

**PowerShell** (no `VAR=x cmd` or `<` redirect there). The separate `-p policy-perf` project keeps the 100k rows in their own volume, so the demo stack's data is untouched and no `down -v` is needed. Stop the demo stack first; both use the same host ports:

```powershell
docker compose down
$env:LIQUIBASE_CONTEXTS = "seed,perf"; docker compose -p policy-perf up --build -d; Remove-Item Env:LIQUIBASE_CONTEXTS
docker run --rm -v "${PWD}/perf:/perf:ro" -e BASE_URL=http://host.docker.internal:8080 grafana/k6 run /perf/policies-load.js
docker compose -p policy-perf down                       # then `docker compose up -d` for the demo stack
```

`BASE_URL` defaults to `http://localhost:8080`. If port 5432 is taken by a local PostgreSQL, set `POSTGRES_PORT` (e.g. `POSTGRES_PORT=5433`) for the compose command; the app container always reaches the database on `db:5432`.

## Scenario (`perf/policies-load.js`)

| Item | Value |
|---|---|
| Load | 10 s ramp-up to **50 VUs**, then **60 s at 50 VUs** |
| Think time | 0.2–0.8 s between actions per VU (a dashboard user, not a tight loop) |
| Mix | **60 % list**, **40 % detail** |
| List calls | random page (0–19), size (20/50/100), sort (all whitelisted fields); random multi-value `status`, `lineOfBusiness`, `region` filters; `q` text search in 20 % of calls (names, company fragments, a policy number prefix, one term with no match); `flagged=true` and `expiringWithinDays` in 10 % each |
| Detail calls | random IDs from 500 real policies collected in `setup()` (spread over the whole table) |
| Thresholds | `http_req_duration p(95)<300` overall **and per endpoint** (`{endpoint:list}`, `{endpoint:detail}`), `http_req_failed rate<0.01` |
| Checks | status 200; list returns a `content` array; detail returns the requested ID |

## Environment

| Item | Value |
|---|---|
| Machine | Laptop, 13th Gen Intel Core i5-13420H (8 cores / 12 threads), Windows 11 |
| Docker | Docker Desktop, Engine 29.10.1 on WSL2; VM with 12 CPUs and 7.6 GiB RAM; no container limits set |
| App | `eclipse-temurin:25-jre` image, `-XX:MaxRAMPercentage=75`, Hikari pool 10 connections (default, shared by all 50 sessions), `open-in-view=false` |
| Database | `postgres:17-alpine`, default configuration |
| Kafka | `apache/kafka:3.9.1` running, messaging enabled (the load test itself sends no events) |
| Dataset | 100,240 rows (`seed` + `perf` contexts, D25) |
| k6 | `grafana/k6` image, k6 v2.4.0, on the same machine (load generator and system under test share the CPUs, so the numbers are conservative) |

## Results

50 VUs, 70 s (10 s ramp + 60 s steady), 6,144 iterations. All 12,288 checks passed and no request failed.

| Endpoint | Requests | p50 | p90 | p95 | p99 | Max | Errors | Target p95 < 300 ms |
|---|---|---|---|---|---|---|---|---|
| `GET /api/v1/policies` | 3,696 | 25.2 ms | 75.8 ms | **104.2 ms** | 187.8 ms | 901 ms | 0 | ✓ |
| `GET /api/v1/policies/{id}` | 2,448 | 4.3 ms | 9.5 ms | **16.3 ms** | 45.9 ms | 830 ms | 0 | ✓ |
| All requests | 6,149 | 13.6 ms | 58.1 ms | **85.0 ms** | 180.7 ms | 901 ms | 0 % | ✓ |

Throughput: about **86 requests/s**, limited by the 0.2–0.8 s think time rather than by the service. The 5 extra requests in "All" are the unmeasured `setup()` calls.

**Summary endpoint** (not part of the k6 mix; 10 sequential `curl` calls each on the same 100k rows, right after the k6 run):

| `GET /api/v1/policies/summary` | Median | Range | Notes |
|---|---|---|---|
| Cache MISS (new `expiringWithinDays` key each call) | 43.6 ms | 39–113 ms | 4 SQL aggregate queries; the slowest was the first call |
| Cache HIT (same key) | 4.1 ms | 3.5–26 ms | Served from Caffeine, no DB connection |

**Connection pool during the run** (`/actuator/metrics/hikaricp.connections.*`, sampled every 5 s during the steady phase): **at most 4 of 10** connections active, **0** threads waiting for one. The pool of 10 is not the bottleneck at 50 sessions.

**Reading the outliers:** the 830–901 ms maxima are isolated requests; p99 stays under 190 ms, so they don't move the percentiles. The cause wasn't investigated; JIT compilation or GC early in the run is a likely suspect, since k6 and the app share the same CPUs.

<details><summary>Raw k6 summary</summary>

```
  █ THRESHOLDS

    http_req_duration
    ✓ 'p(95)<300' p(95)=84.95ms

      {endpoint:detail}
      ✓ 'p(95)<300' p(95)=16.34ms

      {endpoint:list}
      ✓ 'p(95)<300' p(95)=104.16ms

    http_req_failed
    ✓ 'rate<0.01' rate=0.00%

  █ TOTAL RESULTS

    checks_total.......: 12288   172.812615/s
    checks_succeeded...: 100.00% 12288 out of 12288
    checks_failed......: 0.00%   0 out of 12288

    ✓ list: 200
    ✓ list: has content array
    ✓ detail: 200
    ✓ detail: right policy

    HTTP
    http_req_duration..............: avg=28.2ms   min=1.9ms    med=13.59ms p(90)=58.09ms  p(95)=84.95ms  p(99)=180.66ms max=901.03ms
      { endpoint:detail }..........: avg=10.37ms  min=1.9ms    med=4.25ms  p(90)=9.51ms   p(95)=16.34ms  p(99)=45.87ms  max=830.2ms
      { endpoint:list }............: avg=39.94ms  min=3.91ms   med=25.24ms p(90)=75.77ms  p(95)=104.16ms p(99)=187.76ms max=901.03ms
      { expected_response:true }...: avg=28.2ms   min=1.9ms    med=13.59ms p(90)=58.09ms  p(95)=84.95ms  p(99)=180.66ms max=901.03ms
    http_req_failed................: 0.00%   0 out of 6149
    http_reqs......................: 6149    86.476625/s

    EXECUTION
    iteration_duration.............: avg=530.47ms min=204.43ms med=529.3ms p(90)=767.73ms p(95)=798.73ms p(99)=868.31ms max=1.65s
    iterations.....................: 6144    86.406307/s
    vus............................: 8       min=2         max=50
    vus_max........................: 50      min=50        max=50

    NETWORK
    data_received..................: 62 MB   867 kB/s
    data_sent......................: 1000 kB 14 kB/s
```
</details>

## What makes it fast

- An index on every filter and sort column, plus a unique policy number; detail is a primary-key lookup
- Page size capped at 100 (D8); `id` tie-breaker keeps paging deterministic (D9)
- `open-in-view=false`: a connection is held only for the service call, so 10 pooled connections serve 50 sessions
- Summary aggregated in SQL with `GROUP BY` (D6); cached from phase 8 (D10)

## Known limits and the scale path

- **Text search (`q`)** is `lower(col) LIKE '%…%'` over policy number, policyholder name and underwriter (A5, portable SQL). A leading wildcard **can't use a B-tree index**, so each `q` call scans the table. At ~100k rows that is fine (it is inside the list p95), but it grows linearly with the data. The scale path is a **`pg_trgm` GIN index** on those columns (`CREATE EXTENSION pg_trgm; CREATE INDEX … USING gin (lower(policyholder_name) gin_trgm_ops)`), which Postgres uses for `LIKE '%…%'`. It is Postgres-specific, so it would be a separate, clearly marked changeset.
- **Offset pagination** gets slower for deep pages (the database still walks the skipped rows). Keyset/cursor pagination is the fix (D8, future work).
- **`COUNT(*)` for `totalElements`** runs on every list call; with millions of rows, an estimated or capped count would be the next step.
- Further: read replica for the list/summary traffic, response compression.
